# Production deployment

The backend can run in a Java 21 Docker host without a persistent local disk.
The deployment uses environment variables for credentials and external service
configuration; do not put real credentials in this repository or in a checked-in
`.env` file.

## Free-tier outline

A possible no-credit-card starting point is a [Render free web service](https://render.com/pricing)
for the container, a MySQL-compatible free database such as
[TiDB Serverless](https://www.pingcap.com/tidb-serverless/), [Supabase Storage](https://supabase.com/pricing)
for private document objects, and the free tiers of [Groq](https://groq.com/pricing/)
and [Qdrant Cloud](https://qdrant.tech/pricing/). For cloud embeddings, use an
OpenAI-compatible endpoint whose free plan meets the no-card requirement.

Free-plan availability, quotas, regions, signup requirements, and sleeping or
data-retention behavior can change. Confirm that each selected plan currently
allows signup and use without a payment card before creating the service. This
application adds no paid libraries or service dependencies. A free backend may
sleep, and AI/database/storage providers may impose request, storage, or compute
limits.

## Provision services

1. Create a remotely accessible MySQL-compatible database. Copy its JDBC URL,
   username, and password. Include the provider's required TLS parameters in
   `DB_URL`.
2. Create a Qdrant Cloud cluster and copy its HTTPS URL and API key.
3. Create a Supabase project and a **private** Storage bucket. Use the project's
   URL, bucket name, and a server-side service key for the backend only. Never
   use the service key in frontend code. The backend proxies authorized downloads
   and does not expose object-store URLs to users. Confirm the provider's object
   size limit is at least `DOCUMENT_MAX_FILE_SIZE`, or lower the backend upload
   limit to match the selected free plan.
4. Create Groq API credentials and choose chat/vision models available to the
   account.
5. Select an OpenAI-compatible embeddings API that returns vectors with a
   consistent dimension. Ensure its free plan can be used without a card.
6. Deploy `backend/Dockerfile` as a Docker web service (for Render, set the
   repository root directory to `backend`). The container uses
   `SPRING_PROFILES_ACTIVE=prod` and listens on the platform-provided `PORT`.

For the first deployment to a newly created database, set `JPA_DDL_AUTO=update`
to create the current entity tables. After a successful startup, change it to
`validate`. The project currently has no database migration tool; back up the
database before schema changes.

## Required environment variables

Set these in the backend host's secret/environment settings, not in source
control. `DB_URL` is a JDBC URL, for example
`jdbc:mysql://<host>:<port>/<database>?sslMode=VERIFY_IDENTITY`; use the
database provider's exact connection parameters.

| Variable | Purpose |
| --- | --- |
| `SPRING_PROFILES_ACTIVE` | Set to `prod` to enable production JPA and proxy settings. |
| `DB_URL` | MySQL JDBC connection URL. |
| `DB_USERNAME` | Database login name. |
| `DB_PASSWORD` | Database password. |
| `JWT_SECRET` | Base64-encoded signing secret of at least 256 bits; generate a unique value. |
| `GROQ_API_KEY` | Server-side key for Groq chat, vision, and Groq OCR. |
| `QDRANT_URL` | HTTPS URL of the Qdrant cluster. |
| `QDRANT_API_KEY` | Qdrant cluster API key. |
| `CORS_ALLOWED_ORIGINS` | Comma-separated frontend origins, with scheme and host only (no path or trailing slash). |
| `DOCUMENT_STORAGE_PROVIDER` | Set to `supabase` for persistent cloud documents. |
| `SUPABASE_STORAGE_URL` | Supabase project URL, such as `https://<project-ref>.supabase.co`. |
| `SUPABASE_STORAGE_KEY` | Server-side Supabase service key used by the backend. |
| `SUPABASE_STORAGE_BUCKET` | Name of the private object-storage bucket. |
| `EMBEDDING_PROVIDER` | Set to `openai-compatible` for the configurable cloud embeddings adapter. |
| `EMBEDDING_API_BASE_URL` | OpenAI-compatible API base URL, normally ending in `/v1` (the backend adds `/embeddings`). |
| `EMBEDDING_API_KEY` | API key for the selected embedding provider, if that provider requires one. |
| `EMBEDDING_MODEL` | Embedding model identifier accepted by that endpoint. |
| `EMBEDDING_DIMENSIONS` | Exact vector dimension returned by the embedding model; must match the Qdrant collection. |
| `OCR_PROVIDER` | Set to `groq` to use Groq vision for OCR and avoid a Tesseract installation. |

`JWT_SECRET` can be generated with `openssl rand -base64 32`. Rotate it only
with awareness that existing JWTs will stop validating.

## Frontend and CORS

Set the frontend build variable `VITE_API_BASE_URL` to the backend API root,
for example `https://<backend-host>/api`. Set backend
`CORS_ALLOWED_ORIGINS` to the deployed frontend origin, for example
`https://<frontend-host>`. For custom domains, list each exact origin separated
by commas. Do not use `*` with credentialed CORS.

## Optional configuration

Unset optional variables use the defaults in `application.properties`. The
`prod` profile intentionally defaults to Supabase storage, an
OpenAI-compatible embedding endpoint, Groq OCR, and no CORS origins; set the
required provider settings above rather than relying on local-development
defaults.

| Variable | Purpose |
| --- | --- |
| `PORT` | HTTP port supplied by the hosting platform; defaults to `8080`. |
| `JPA_DDL_AUTO` | Production Hibernate schema action; defaults to `validate`. |
| `JWT_EXPIRATION_MS` | JWT lifetime in milliseconds; defaults to `3600000`. |
| `GROQ_BASE_URL` | Groq OpenAI-compatible API base URL; defaults to `https://api.groq.com/openai/v1`. |
| `GROQ_CHAT_MODEL` | Groq chat model; defaults to `openai/gpt-oss-20b`. |
| `GROQ_VISION_MODEL` | Groq vision/OCR model; defaults to `qwen/qwen3.8-27b`. |
| `GROQ_VISION_TIMEOUT_SECONDS` | Timeout for a Groq vision request; defaults to `60`. |
| `QDRANT_COLLECTION` | Vector collection name; defaults to `campusgpt_documents`. |
| `OLLAMA_BASE_URL` | Local Ollama URL when `EMBEDDING_PROVIDER=ollama`; defaults to `http://localhost:11434`. |
| `OLLAMA_EMBEDDING_MODEL` | Local Ollama model when using that provider; defaults to `bge-m3`. |
| `DOCUMENT_STORAGE_DIR` | Persistent local directory when `DOCUMENT_STORAGE_PROVIDER=local`. |
| `TESSERACT_EXECUTABLE` | Tesseract executable when `OCR_PROVIDER=tesseract`; defaults to `tesseract`. |
| `TESSERACT_LANGUAGES` | Tesseract language list; defaults to `eng`. |
| `DOCUMENT_MAX_FILE_SIZE` | Maximum uploaded file size; defaults to `200MB`. |
| `DOCUMENT_MAX_REQUEST_SIZE` | Maximum multipart request size; defaults to `210MB`. |
| `DOCUMENT_MAX_ARCHIVE_EXPANDED_SIZE` | Maximum total expanded office archive size; defaults to `1GB`. |
| `DOCUMENT_MAX_ARCHIVE_ENTRY_COUNT` | Maximum OOXML archive entries; defaults to `10000`. |
| `DOCUMENT_MAX_ARCHIVE_ENTRY_SIZE` | Maximum expanded OOXML entry size; defaults to `128MB`. |
| `DOCUMENT_MAX_ARCHIVE_INFLATE_RATIO` | Maximum archive compression ratio; defaults to `100`. |
| `DOCUMENT_PROCESSING_MAX_PAGES` | Maximum PDF pages processed; defaults to `100`. |
| `DOCUMENT_PROCESSING_MAX_SEGMENTS` | Maximum extracted text segments; defaults to `50000`. |
| `DOCUMENT_PROCESSING_MAX_IMAGE_PIXELS` | Maximum decoded image pixel count; defaults to `100000000`. |
| `DOCUMENT_PROCESSING_CONCURRENCY` | Background document-processing workers; defaults to `1`. |
| `DOCUMENT_PROCESSING_QUEUE_CAPACITY` | Queued document-processing jobs; defaults to `20`. |
| `DOCUMENT_PROCESSING_OCR_DPI` | PDF render resolution for OCR; defaults to `150`. |
| `DOCUMENT_VISION_ENABLED` | Enables Groq visual analysis; defaults to `true`. |
| `DOCUMENT_VISION_MAX_PAGES` | Maximum PDF pages visually analyzed; defaults to `20`. |
| `DOCUMENT_VISION_DPI` | PDF render resolution for visual analysis; defaults to `150`. |
| `DOCUMENT_VISION_MAX_IMAGE_DIMENSION` | Maximum image side length in pixels; defaults to `2048`. |
| `DOCUMENT_VISION_MAX_IMAGE_BYTES` | Maximum encoded image size sent for visual analysis; defaults to `5242880`. |
| `DOCUMENT_VISION_CONCURRENCY` | Concurrent visual requests; defaults to `2`. |
| `DOCUMENT_VISION_SLOT_WAIT_SECONDS` | Maximum wait for a visual-request slot; defaults to `30`. |

When using local BGE-M3, `EMBEDDING_PROVIDER` can be `ollama`; that deployment
must provide Ollama and the `bge-m3` model at `OLLAMA_BASE_URL`. When changing
embedding models, set `EMBEDDING_DIMENSIONS` to the model's actual output size
and use a new `QDRANT_COLLECTION` (or re-create and re-index the old collection).
Changing embedding models without re-indexing makes existing document vectors
incompatible.

`OCR_PROVIDER` accepts `tesseract`, `groq`, or `disabled`. `groq` uses the
configured Groq vision model for scanned PDF/image text and requires
`GROQ_API_KEY`; `disabled` skips OCR but leaves PDFBox/Tika and Office/text
extraction enabled. Local OCR requires Tesseract and its requested language
data to be installed in the runtime image.

## Storage and privacy notes

Supabase Storage must be private. All file routes remain behind the existing
JWT authentication and document-owner checks; object keys are not treated as
authorization. Keep the Supabase service key, database password, Groq key,
embedding key, Qdrant key, and JWT secret in backend-only secret settings.
With cloud storage, temporary processing copies are removed after extraction.
The backend still uses temporary local files to validate uploads and to feed
PDFBox, Tika, and Office extractors. Those temporary files do not replace
persistent object storage. The default local-development setup also expects
Ollama at `http://localhost:11434`, a local document directory, and a Tesseract
binary; the production defaults above avoid those runtime dependencies.
