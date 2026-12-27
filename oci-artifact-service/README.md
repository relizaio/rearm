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
| `PUSH_PULL_TOKEN_TIMEOUT_SECONDS` | `30` | Time limit of `/push` and `/pull` for getting one token for the registry, with the retries of the request, 1 to 3600. Each of the five tries of `/pull` has the whole time again. The time of a transfer does not count |
| `SERVER_READ_HEADER_TIMEOUT_SECONDS` | `0` | Time a client has to send its request headers, 0 to 3600. `0` means no limit |
| `SERVER_IDLE_TIMEOUT_SECONDS` | `0` | How long an idle kept-alive connection stays open, 0 to 3600. `0` means no limit |
| `CONTENT_API_MODE` | `off` | Which content routes exist: `off`, `read` or `read-write`. See [Content routes](#content-routes-optional) |
| `CONTENT_API_MAX_PAGE_SIZE` | `1000` | Largest page of a tag list, 1 to 10000 |
| `CONTENT_API_REGISTRY_TIMEOUT_SECONDS` | `30` | Time limit of one registry call that moves no file, of the wait until the registry begins to send or take a file, and of its answer after the last byte of a file it takes, 1 to 3600 |
| `CONTENT_API_IDLE_TIMEOUT_SECONDS` | `60` | Longest time a caller may take nothing of an answer or send nothing of a request body, and a registry may send or take nothing in the middle of a file, 1 to 3600 |
| `CONTENT_API_MAX_BLOB_BYTES` | `8589934592` | Largest file a caller may store with `PUT /v1/blob` and largest size a manifest it writes may name, 1 to 9007199254740992. Reading has no size limit |
| `CONTENT_API_MAX_MANIFEST_BYTES` | `4194304` | Largest manifest to read or write, 1 to 4194304 |
| `CONTENT_API_MAX_STREAMS` | `16` | File transfers open at one time, reads and uploads together, 1 to 1024. A further one gets `busy` |
| `CONTENT_API_STREAM_TIMEOUT_SECONDS` | `3600` | Time limit of one file transfer, and of one manifest write with all its registry calls, 1 to 86400 |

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

Apart from the decompression described under Compression, the file is returned as it is stored: the service never unpacks an archive, whatever the annotations of the artifact say.

### Health Check
```bash
curl http://localhost:8083/health
```

### Content routes (optional)

Routes under `/v1` for callers that work with the content of a repository directly. They do not exist unless `CONTENT_API_MODE` is set:

| `CONTENT_API_MODE` | Routes |
|---|---|
| unset or `off` | none |
| `read` | `GET /v1/tags`, `GET` and `HEAD` of `/v1/manifest`, `GET` and `HEAD` of `/v1/blob` |
| `read-write` | those of `read`, `PUT /v1/blob` and `PUT /v1/manifest` |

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

`next` is there when more tags may follow: send its value as `last` to get the next page. Tags come in the order of the registry; the service does not sort them. The registry must honour `last` on tag lists. When its page holds the very tag given as `last`, the answer is `registry_response_invalid`, since following `next` would never end.

The `PUT` routes take a request body, the others refuse one. A query string has at most 2048 bytes.

#### Read a manifest

```bash
curl 'http://localhost:8083/v1/manifest?repo=example/files&ref=v1'
```

| Parameter | Description |
|---|---|
| `repo` | Repository name, required |
| `ref` | Tag or sha256 digest, required |

The answer is the manifest byte for byte as it is stored. `Content-Type` is its media type, `Docker-Content-Digest` its digest and `Content-Length` its size. The service has checked size and digest before it sends the first byte. A manifest larger than `CONTENT_API_MAX_MANIFEST_BYTES` is not returned; the answer is `registry_response_invalid`.

`HEAD` with the same parameters gives the same three headers without the manifest, which is the way to look up what a tag names. For a tag it needs a registry that sends the header `Docker-Content-Digest`.

At most 32 manifests are read or written at one time. A further `GET` or `PUT` gets `busy`.

#### Read a file

```bash
curl --fail -o data.tar.gz 'http://localhost:8083/v1/blob?repo=example/files&digest=sha256:<64 hexadecimal digits>'
```

| Parameter | Description |
|---|---|
| `repo` | Repository name, required |
| `digest` | sha256 digest of the file, as a manifest names it, required |

The answer is the file byte for byte as it is stored: it is not decompressed, and no file name is given. `Content-Type` is always `application/octet-stream`. A `Range` header is ignored; the answer is the whole file with status 200.

The file passes through as a stream, with no copy on disk, so the service checks the digest while it sends. It holds back the last part (at most 1 MiB) until all bytes have come and have the right digest. When something goes wrong after the headers were sent, the status is 200 already, and the answer just ends: it is shorter than its `Content-Length`, and the connection is closed. The cause is in the log of the service. Therefore:

- **A body shorter than `Content-Length` is a failure.** Discard what arrived. HTTP clients report this as an error, `curl` with exit code 18.
- **Check the digest of what you received** before you use it.

`HEAD` with the same parameters gives the same headers without the file, or 404 when the file is not stored in that repository. It does not read the file, so it does not check the digest.

#### Store a file

```bash
curl --fail-with-body -T data.tar.gz 'http://localhost:8083/v1/blob?repo=example/files&digest=sha256:<64 hexadecimal digits>'
```

```json
{"digest":"sha256:<64 hexadecimal digits>","size":1048576}
```

| Parameter | Description |
|---|---|
| `repo` | Repository name, required |
| `digest` | sha256 digest of the file, required |

The request body is the file. It is stored byte for byte as it is sent, under the given digest: it is not compressed, and `Content-Type` is ignored. The request must state its `Content-Length`; a request without one, or with a body in chunks, gets `length_required`. A file has at least one byte: a `Content-Length` of zero gets `empty_file`, and the registry is not asked. A file larger than `CONTENT_API_MAX_BLOB_BYTES` gets `too_large` before its body is read.

The file passes through as a stream, with no copy on disk. The service holds the last bytes back until it has checked the digest of the whole file, so a file with another digest is not stored. Therefore:

- **The file is stored when the answer is 201.** After any other answer, or a connection that closes without one, take it as not stored. It may be stored all the same when the failure came after its last byte. Sending it again does no harm: a file that is stored already gets the same 201.
- **There is no upload in parts and no resuming.** A broken upload is sent again from its start; the service does not repeat it.
- **Refusals can come early.** The service may answer and close the connection before it has read the body. A caller that goes on sending may then see a broken connection in place of the answer. The header `Expect: 100-continue`, which `curl` sends with a large file, lets the caller hear of a refusal before it sends anything.

To save sending a file that is there already, ask with `HEAD` first. A broken upload can leave an unfinished one at the registry, which stays until the registry's own clean-up. The registry may also remove a file that no manifest names.

#### Write a manifest

```bash
curl --fail-with-body -X PUT --data-binary @manifest.json \
  -H 'Content-Type: application/vnd.oci.image.manifest.v1+json' \
  'http://localhost:8083/v1/manifest?repo=example/files&tag=v1&expect=absent'
```

```json
{"digest":"sha256:<64 hexadecimal digits>","size":562,"mediaType":"application/vnd.oci.image.manifest.v1+json","tag":"v1"}
```

| Parameter | Description |
|---|---|
| `repo` | Repository name, required |
| `tag` | Tag to store the manifest under, required |
| `digest` | sha256 digest of the manifest. Another body gets `digest_mismatch` |
| `expect` | What the tag must name before the write: `absent` for a tag that does not exist, or a sha256 digest. Otherwise the answer is `tag_exists` or `tag_changed`. Without it the tag is written whatever it names |

The request body is the manifest. It is stored byte for byte as it is sent. `Content-Type` is `application/vnd.oci.image.manifest.v1+json` or `application/vnd.oci.image.index.v1+json`, with nothing added; other types get `unsupported_media_type`. The request must state its `Content-Length`, at most `CONTENT_API_MAX_MANIFEST_BYTES`. To store a manifest under a second tag, send the same bytes with the other tag.

Store the files first, then the manifest. The service checks these things before it writes the tag, and `detail` names the member of the manifest that was refused:

- `schemaVersion` is 2, and `mediaType` is there and the same as `Content-Type`. `artifactType`, when given, is a media type.
- An image manifest has a `config` and `layers`; an index has `manifests`. Together at most 10000 entries. Each has a media type, a sha256 digest and a size from 0 to `CONTENT_API_MAX_BLOB_BYTES`.
- There is no `subject`, and no entry has `urls`.
- No entry has the annotation `io.deis.oras.content.unpack`, which asks the program that downloads the content to unpack it.
- The config and the layers of an image manifest are files, not manifests: a media type of a manifest or an index is refused there.
- Each file an image manifest names is stored in the same repository, or the answer is `blob_unknown` with the digest as `detail`, and it has the size the manifest gives.
- Each manifest an index names is stored in the same repository, or the answer is `manifest_unknown` with the digest as `detail`, and it has the media type and the size the index gives. `manifest_unknown` is given only when the registry answered the lookup of that manifest with not found; when several manifests are missing, the answer names one of them. A lookup that failed in any other way gives one of the `registry_` codes, `client_closed` or `internal`, without `detail`. A stored manifest that is larger than `CONTENT_API_MAX_MANIFEST_BYTES` is not accepted as an entry: the answer is `registry_response_invalid`, as when it is read. The entry is not read: what an index inside the index names is not looked up.

Store the manifests first, then the index that names them. Give each of them a tag of its own: a manifest whose tag was written again may no longer be stored (see below). The check and the write are two steps, so a manifest that goes away at the registry in between is not noticed. The registry may make a check of its own and refuse the index: the answer is then `blob_unknown` or `registry_refused`, without a digest.

What to know about tags:

- **The manifest is stored under the tag when the answer is 201.** After any other answer that is not a refusal of the request itself, or a connection that closes without one, it is not known. Read the tag back before you write it again.
- **A tag that is written again names the new manifest.** The old manifest may no longer be readable, not even by its digest, unless it has another tag. Give a manifest that must stay a tag of its own.
- **`expect` compares and writes within one running service.** The service writes a tag for one caller at a time. Another instance, `/push`, any other client of the registry, or an earlier write that got no answer can still change the tag in between. Where that matters, read the tag back.

An instance that serves `/pull` should not serve it for repositories that callers of a `read-write` instance can write to, unless those callers are trusted as much as its registry login. Set `PUSH_PULL_ROUTES=off` where the old routes are not needed.

#### Errors

An error answer has the code in the header `X-Error-Code` and in a JSON body. The answer to a `HEAD` has the header only. `detail`, when present, names the part of the request that was refused:

```json
{"error":{"code":"invalid_parameter","message":"A part of the request is missing or not valid.","detail":"n"}}
```

`busy` and `registry_busy` come with a `Retry-After` header. The table is the full list.

A code that speaks of the content (`not_found`, `blob_unknown`, `manifest_unknown`, `digest_mismatch`, `too_large`, `tag_exists`, `tag_changed`) is given on the service's own check of the request or on the registry's own answer to the call that asked. A registry call that ended without such an answer, for example because a token for it could not be got, gives one of the `registry_` codes, `client_closed` or `internal`, without `detail`; when the body of the request itself ended the call, the code is that of the body (`client_timeout`, `size_mismatch`, `digest_mismatch`). No write is sent to the registry after a call that ended so. When the call that ended so was the write itself, the content may be stored all the same, as said above for a file and for a manifest: a file can be sent again, and a tag is read back before it is written again. A request that only reads is never answered `too_large` or `digest_mismatch`: when the registry refuses a read with such a status, the answer is `registry_refused`.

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
| `empty_file` | 400 | A file of length zero is not stored. |
| `blob_unknown` | 400 | The manifest names a file that is not stored in the repository. |
| `manifest_unknown` | 400 | The index names a manifest that is not stored in the repository. |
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

