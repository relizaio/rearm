package main

import (
	"errors"
	"io"
	"mime/multipart"
	"net/http"
	"os"
	"path/filepath"
	"time"

	"github.com/gabriel-vasile/mimetype"
	"github.com/gin-gonic/gin"
	"github.com/google/uuid"
	ociSpecv1 "github.com/opencontainers/image-spec/specs-go/v1"
	"oras.land/oras-go/v2/errdef"
)

func main() {
	initLogger()
	sugar := getLogger()
	defer sugar.Sync()

	sugar.Info("OCI Artifact Service initializing")
	if registryNamespace() == "" {
		sugar.Warn("OCIARTIFACTS_REGISTRY_NAMESPACE is not set: repository names are " +
			"validated for grammar only, namespace containment is DISABLED. Set the " +
			"env var to restrict pushes/pulls to a single registry namespace.")
	}
	settings, err := loadServiceSettings()
	if err != nil {
		sugar.Fatalw("Invalid setting", "error", err)
	}
	sugar.Infow("Content routes", "mode", string(settings.mode))
	server := newServer(settings, newRouter())
	sugar.Info("Server starting on port 8083")
	if err := server.ListenAndServe(); err != nil {
		sugar.Fatalw("Server stopped", "error", err)
	}
}

// newServer builds the server around the router. With the settings at their
// defaults it has no time limits.
func newServer(settings serviceSettings, router *gin.Engine) *http.Server {
	return &http.Server{
		Addr:              ":8083",
		Handler:           router.Handler(),
		ReadHeaderTimeout: settings.readHeaderTimeout,
		IdleTimeout:       settings.idleTimeout,
	}
}

// ginMode returns the gin mode the service runs in: the value of GIN_MODE when
// it is set and not empty, else release. Unset and empty are the same case.
func ginMode() string {
	if mode := os.Getenv(gin.EnvGinMode); mode != "" {
		return mode
	}
	return gin.ReleaseMode
}

// newRouter sets the gin mode and builds the engine with its middleware and
// routes. The mode is set before gin.New(), which prints the debug warning.
func newRouter() *gin.Engine {
	gin.SetMode(ginMode())
	r := gin.New()
	r.SetTrustedProxies([]string{"127.0.0.1"})
	r.Use(gin.Recovery())
	setGinConfigurations(r)

	// main ends the process on a bad setting before it comes here. If there is
	// one all the same, none of the optional routes is added.
	settings, err := loadServiceSettings()
	if err != nil {
		getLogger().Errorw("Invalid setting; content routes are off", "error", err)
		settings = serviceSettings{mode: contentAPIOff, pushPull: pushPullOn}
	}

	if settings.pushPull == pushPullOn {
		r.POST("/push", uploadFile)
		r.GET("/pull", downloadFile)
	}
	r.GET("/health", healthCheck)

	if settings.mode != contentAPIOff {
		api := newContentAPI(settings.limits)
		r.GET("/v1/tags", api.listTags)
		r.GET("/v1/manifest", api.readManifest)
		r.HEAD("/v1/manifest", api.lookUpManifest)
		r.GET("/v1/blob", api.readFile)
		r.HEAD("/v1/blob", api.lookUpFile)
		if settings.mode == contentAPIReadWrite {
			r.PUT("/v1/blob", api.storeFile)
			r.PUT("/v1/manifest", api.writeManifest)
		}
	}
	return r
}

func setGinConfigurations(router *gin.Engine) {
	// LOG_HEALTH_CHECK env var controls whether health check requests are logged
	// Default is false (health checks are not logged to reduce log noise)
	logHealthCheck := os.Getenv("LOG_HEALTH_CHECK") == "true"

	// Custom zap logger middleware for Gin
	router.Use(func(c *gin.Context) {
		start := time.Now()
		path := c.Request.URL.Path
		query := c.Request.URL.RawQuery

		// Skip health check logging if configured
		if !logHealthCheck && path == "/health" {
			c.Next()
			return
		}

		c.Next()

		sugar := getLogger()
		latency := time.Since(start)
		sugar.Infow("HTTP request",
			"method", c.Request.Method,
			"path", path,
			"query", query,
			"status", c.Writer.Status(),
			"latency", latency.String(),
			"client_ip", c.ClientIP(),
			"user_agent", c.Request.UserAgent(),
		)
	})
}

type Form struct {
	File        *multipart.FileHeader `form:"file" binding:"required"`
	Repo        string                `form:"repo"`
	Tag         string                `form:"tag"`
	InputDigest string                `form:"inputDigest"`
}

type OASResponse struct {
	OciResponse       ociSpecv1.Descriptor `json:"ociResponse"`
	FileSHA256Digest  string               `json:"fileSHA256Digest"`            // Original file digest
	Compressed        bool                 `json:"compressed"`                  // Whether file was compressed
	CompressionStats  string               `json:"compressionStats,omitempty"`  // Compression statistics
	OriginalMediaType string               `json:"originalMediaType,omitempty"` // Original media type before compression
	OriginalSize      int64                `json:"originalSize,omitempty"`      // Original uncompressed size
	CompressedSize    int64                `json:"compressedSize,omitempty"`    // Compressed size
}

func uploadFile(c *gin.Context) {
	var form Form
	if err := c.ShouldBind(&form); err != nil {
		getLogger().Errorw("Failed to bind upload form", "error", err)
		c.String(http.StatusBadRequest, "Invalid request: %v", err)
		return
	}

	if form.File == nil {
		getLogger().Errorw("No file provided in upload request")
		c.String(http.StatusBadRequest, "No file provided")
		return
	}

	// Open the uploaded file
	uploadedFile, err := form.File.Open()
	if err != nil {
		c.String(http.StatusInternalServerError, "Error opening uploaded file")
		return
	}
	defer uploadedFile.Close()

	// Create a temporary file to store the uploaded file
	tempFile, err := os.CreateTemp("", "uploaded-*.tmp")
	if err != nil {
		c.String(http.StatusInternalServerError, "Error creating temporary file")
		return
	}
	defer tempFile.Close()
	defer os.Remove(tempFile.Name())
	// Copy the uploaded file to the temporary file
	_, err = io.Copy(tempFile, uploadedFile)
	if err != nil {
		c.String(http.StatusInternalServerError, "Error copying uploaded file to temporary file")
		return
	}

	// Calculate checksum on ORIGINAL data (before compression)
	tempFile, checksum, err := CalculateSHA256(tempFile)
	if err != nil {
		c.String(http.StatusInternalServerError, "Error Calculating Checksum: ", err)
		return
	}

	// Verify integrity
	if len(form.InputDigest) > 0 && form.InputDigest != "" && checksum != form.InputDigest {
		getLogger().Errorw("File Integrity Check Failed",
			"expected", form.InputDigest,
			"actual", checksum,
		)
		c.String(http.StatusBadRequest, "File Integrity Check Failed")
		return
	}

	// Detect MIME type
	mimeType, err := DetectMimeType(tempFile)
	if err != nil {
		mimeType = "application/octet-stream"
	}

	// Smart compression based on MIME type
	fileToUpload := tempFile
	var compressionMetadata *CompressionMetadata
	var compressedFile *os.File

	if ShouldCompress(mimeType) {
		compressedFile, compressionMetadata, err = CompressFile(tempFile, mimeType)
		if err != nil {
			getLogger().Warnw("Compression failed", "error", err, "mime_type", mimeType)
			// Continue with uncompressed file
		} else if compressionMetadata != nil {
			fileToUpload = compressedFile
			defer compressedFile.Close()
			defer os.Remove(compressedFile.Name())
		}
	}

	repo, err := validateRepo(form.Repo)
	if err != nil {
		getLogger().Warnw("Rejected repository name", "error", err, "repo", form.Repo)
		c.String(http.StatusBadRequest, "invalid repo")
		return
	}
	oc, err := GetOrasClient(repo)
	if err != nil {
		c.String(http.StatusInternalServerError, "Error creating oras client: ", err)
		return
	}

	resp, err := oc.PushArtifact(c, fileToUpload, form.Tag, mimeType, compressionMetadata)
	if err != nil {
		invalidateOrasClient(repo)
		getLogger().Errorw("Error Pushing Artifact", "error", loggedError(err), "repo", form.Repo, "tag", form.Tag)
		c.String(http.StatusBadRequest, "Error Pushing Artifact: ", err)
		return
	}

	response := &OASResponse{
		OciResponse:      resp,
		FileSHA256Digest: checksum, // Original file checksum
		Compressed:       compressionMetadata != nil,
	}

	if compressionMetadata != nil {
		response.CompressionStats = GetCompressionStats(compressionMetadata)
		response.OriginalMediaType = mimeType
		response.OriginalSize = compressionMetadata.OriginalSize
		response.CompressedSize = compressionMetadata.CompressedSize
	} else {
		// No compression, original and compressed are the same
		response.OriginalMediaType = mimeType
		response.OriginalSize = resp.Size
	}

	c.JSON(200, response)

}
func downloadFile(c *gin.Context) {
	var form Form
	c.ShouldBind(&form)

	repo, err := validateRepo(form.Repo)
	if err != nil {
		getLogger().Warnw("Rejected repository name", "error", err, "repo", form.Repo)
		c.String(http.StatusBadRequest, "invalid repo")
		return
	}
	oc, err := GetOrasClient(repo)
	if err != nil {
		c.String(http.StatusInternalServerError, "Error creating oras client: ", err)
		return
	}
	dirToDownload := uuid.New().String()
	_, err = oc.PullArtifact(c, form.Tag, dirToDownload)
	if err != nil {
		// Surface a definitive registry not-found as 404 so callers can
		// distinguish "this tag does not exist in this repo" (safe to probe
		// elsewhere / record as missing) from transient server errors.
		// Previously every pull failure was a 500, which forced rebom's
		// legacy fallback to guess. errors.Is ONLY: oras-go wraps
		// errdef.ErrNotFound for MANIFEST_UNKNOWN / NAME_UNKNOWN, and the 404
		// must stay authoritative -- rebom makes DURABLE decisions on it
		// (permanent rawBomMissing stamp), so a substring match over
		// arbitrary error text (proxy bodies, future oras phrasing) could
		// poison a stamp with no self-healing path.
		if errors.Is(err, errdef.ErrNotFound) {
			c.String(http.StatusNotFound, "Artifact not found: ", err)
			return
		}
		c.String(http.StatusInternalServerError, "Error Pulling artifact: ", err)
		return
	}

	targetDir := filepath.Join("/tmp", dirToDownload)
	files, err := os.ReadDir(targetDir)
	if err != nil {
		c.String(http.StatusInternalServerError, "Error reading directory: ", err)
		return
	}

	targetFile := files[0]
	targetPath := filepath.Join("/tmp", dirToDownload, targetFile.Name())

	// Detect compression by the zstd magic number. The compression
	// annotations live on the LAYER descriptor, but the pull returns the
	// MANIFEST descriptor, so they are not visible here -- and older
	// artifacts carry a wrong io.reliza.original.mediatype value anyway
	// (the pre-fix push detected it on the already-compressed blob).
	isCompressed := false
	file, err := os.Open(targetPath)
	if err == nil {
		defer file.Close()
		compressed, err := IsFileCompressed(file)
		if err == nil && compressed {
			isCompressed = true
		}
	}

	finalPath := targetPath
	var decompressedFile *os.File

	if isCompressed {
		compressedFile, err := os.Open(targetPath)
		if err != nil {
			c.String(http.StatusInternalServerError, "Error opening compressed file: ", err)
			return
		}
		defer compressedFile.Close()

		decompressedFile, err = DecompressFile(compressedFile)
		if err != nil {
			getLogger().Errorw("Decompression failed", "error", err)
			c.String(http.StatusInternalServerError, "Error decompressing file: ", err)
			return
		}
		defer decompressedFile.Close()
		defer os.Remove(decompressedFile.Name())

		finalPath = decompressedFile.Name()
	}

	// Detect the media type on the (decompressed) content being served
	mimeType, err := mimetype.DetectFile(finalPath)
	if err != nil {
		c.String(http.StatusInternalServerError, "Error Determining mimetype: ", err)
		return
	}
	mimeTypeStr := mimeType.String()
	extension := mimeType.Extension()

	c.Header("Content-Description", "File Transfer")
	c.Header("Content-type", mimeTypeStr)
	c.Header("Content-Disposition", "attachment; filename="+form.Tag+extension)
	c.File(finalPath)

	err = os.RemoveAll("/tmp/" + dirToDownload)
	if err != nil {
		getLogger().Warnw("Error deleting file", "error", err, "dir", dirToDownload)
	}

}

func healthCheck(c *gin.Context) {
	usernamePresent := os.Getenv("REGISTRY_USERNAME")
	tokenPresent := os.Getenv("REGISTRY_TOKEN")
	hostPresent := os.Getenv("REGISTRY_HOST")
	if usernamePresent != "" && tokenPresent != "" && hostPresent != "" {
		c.IndentedJSON(http.StatusOK, gin.H{"health": "OK"})
	} else {
		getLogger().Fatal("REGISTRY_USERNAME or REGISTRY_TOKEN or REGISTRY_HOST not set")
	}

}
