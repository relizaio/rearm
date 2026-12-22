# `reliza-oci-artifacts-client`

## About

Pull and Push OCI artifacts over http

## Config
Set the following env

```
export REGISTRY_USERNAME=<USERNAME>
export REGISTRY_TOKEN=<TOKEN>
export REGISTRY_HOST=<HOST>
```

### Optional Environment Variables

| Variable | Default | Description |
|---|---|---|
| `USE_PLAIN_HTTP` | `false` | Use plain HTTP instead of HTTPS when communicating with the registry |
| `LOG_TYPE` | `plain` | Log format: `plain` (human-readable) or `json` (structured JSON) |
| `LOG_LEVEL` | `info` | Log level: `debug`, `info`, `warn`, `error`, `dpanic`, `panic`, `fatal` |
| `LOG_HEALTH_CHECK` | `false` | Log health check requests (`/health` endpoint) |
| `GIN_MODE` | `release` | gin mode: `release` or `debug`. Unset or empty means `release`. `debug` is for debugging only: the service then prints the gin warning, its route list and gin debug lines at start, and a recovered panic logs the request headers. Any other value stops the service at start |
| `PUSH_PULL_ROUTES` | `on` | `on` or `off`. `off` leaves out `/push` and `/pull`; `/health` stays |
| `SERVER_READ_HEADER_TIMEOUT_SECONDS` | `0` | Time a client has to send its request headers, 0 to 3600. `0` means no limit |
| `SERVER_IDLE_TIMEOUT_SECONDS` | `0` | How long an idle kept-alive connection stays open, 0 to 3600. `0` means no limit |
| `CONTENT_API_MODE` | `off` | Which content routes exist: `off`, `read` or `read-write`. See [Content routes](#content-routes-optional) |
| `CONTENT_API_MAX_PAGE_SIZE` | `1000` | Largest page of a tag list, 1 to 10000 |
| `CONTENT_API_REGISTRY_TIMEOUT_SECONDS` | `30` | Time limit of one registry call that moves no file, 1 to 3600 |
| `CONTENT_API_IDLE_TIMEOUT_SECONDS` | `60` | Longest time a caller may take nothing of an answer, 1 to 3600 |
| `CONTENT_API_MAX_BLOB_BYTES` | `8589934592` | Largest file, 1 to 9007199254740992. Checked at start, no route uses it yet |
| `CONTENT_API_MAX_MANIFEST_BYTES` | `4194304` | Largest manifest, 1 to 4194304. Checked at start, no route uses it yet |
| `CONTENT_API_MAX_STREAMS` | `16` | File transfers open at one time, 1 to 1024. Checked at start, no route uses it yet |
| `CONTENT_API_STREAM_TIMEOUT_SECONDS` | `3600` | Time limit of one file transfer, 1 to 86400. Checked at start, no route uses it yet |

A value of these settings (from `PUSH_PULL_ROUTES` down) that is not allowed stops the service at start. The `CONTENT_API_*` limits are read only when `CONTENT_API_MODE` is not `off`.

## Usage

### Push Artifact

/push :
```
curl --location --request POST '/push' \
--header 'username: <USERNAME>' \
--header 'token: <TOKEN>' \
--form 'file=@"<PATH_TO_FILE>"' \
--form 'registry="<REGISTRY_HOST>"' \
--form 'repo="<REPOSITORY>"' \
--form 'tag="<TAG>"'
```

### Pull Artifact

/pull :
```
curl -O --location --request GET '/pull?registry<REGISTRY_HOST>=&repo=<REPOSITORY>&tag=<TAG>' \
--header 'username: <USERNAME>' \
--header 'token: <TOKEN>'
```

### Health Check
```bash
curl http://localhost:8083/health
```

### Content routes (optional)

Routes under `/v1` for callers that work with the content of a repository directly. They do not exist unless `CONTENT_API_MODE` is set:

| `CONTENT_API_MODE` | Routes |
|---|---|
| unset or `off` | none |
| `read` | `GET /v1/tags` |
| `read-write` | the same as `read` in this version |

The service does not check who calls it. What an instance can do is what its registry login can do, for everyone who can reach the instance. The routes delete nothing.

#### List tags

```bash
curl 'http://localhost:8083/v1/tags?repo=example/files&n=2'
```

```json
{"tags":["stable","v1"],"next":"v1"}
```

| Parameter | Description |
|---|---|
| `repo` | Repository name, required |
| `n` | Page size, 1 to `CONTENT_API_MAX_PAGE_SIZE`. Default 100, or `CONTENT_API_MAX_PAGE_SIZE` if that is smaller |
| `last` | List the tags after this one |

`next` is there when more tags may follow: send its value as `last` to get the next page. Tags come in the order of the registry; the service does not sort them. The registry must honour `last` on tag lists. When its page holds the very tag given as `last`, the answer is `registry_response_invalid`, since following `next` would never end. The request must have no body, and its query string at most 2048 bytes.

#### Errors

An error answer has the code in the header `X-Error-Code` and in a JSON body. `detail`, when present, names the part of the request that was refused:

```json
{"error":{"code":"invalid_parameter","message":"A part of the request is missing or not valid.","detail":"n"}}
```

`busy` and `registry_busy` come with a `Retry-After` header. The table is the full list; some of its codes are not sent by any route yet.

| Code | Status | Message |
|---|---|---|
| `invalid_repo` | 400 | The repository name is missing or not allowed. |
| `invalid_tag` | 400 | The tag is missing or not valid. |
| `invalid_digest` | 400 | The digest is missing or not a valid sha256 digest. |
| `invalid_reference` | 400 | The reference is neither a valid tag nor a valid digest. |
| `invalid_parameter` | 400 | A part of the request is missing or not valid. |
| `invalid_manifest` | 400 | The manifest is not valid. |
| `digest_mismatch` | 400 | The content does not have the given digest. |
| `size_mismatch` | 400 | The request body ended before its stated length. |
| `blob_unknown` | 400 | The manifest names a file that is not stored in the repository. |
| `not_found` | 404 | The repository, tag, manifest or file was not found. |
| `tag_exists` | 409 | The tag exists already. |
| `tag_changed` | 409 | The tag does not name the expected manifest. |
| `length_required` | 411 | The request must state the length of its body. |
| `too_large` | 413 | The content is larger than allowed. |
| `unsupported_media_type` | 415 | The media type is not supported. |
| `client_timeout` | 408 | The client made no progress for too long. |
| `client_closed` | 400 | The client closed the connection before the answer. |
| `busy` | 503 | The service is busy. Try again. |
| `registry_denied` | 403 | The registry did not allow the operation. |
| `registry_refused` | 502 | The registry refused the request. |
| `registry_unsupported` | 501 | The registry does not support the operation. |
| `registry_busy` | 503 | The registry is busy. Try again. |
| `registry_unavailable` | 502 | The registry is not available. |
| `registry_timeout` | 504 | The registry call took too long. |
| `registry_response_invalid` | 502 | The answer of the registry is not valid. |
| `internal` | 500 | The service failed. |

## Testing

```bash
go test -v ./...
```

## Compression

Automatically compresses JSON, XML, YAML, and text files. Skips Docker images, archives, and binaries. Transparent decompression on pull.

