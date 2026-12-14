package crucible.lens.data.upload

import crucible.lens.data.api.ApiClient
import crucible.lens.data.api.ApiResult
import crucible.lens.data.model.AssociatedFile
import crucible.lens.data.model.MultipartPartRequest
import crucible.lens.data.model.MultipartStatus
import crucible.lens.data.model.SignedPart
import crucible.lens.data.model.SignedPartsResponse
import crucible.lens.data.model.Thumbnail
import crucible.lens.data.model.ThumbnailCreateRequest
import crucible.lens.data.model.UploadedPart
import crucible.lens.data.util.crc32cBase64
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

class DatasetFileUploaderTest {
    @Test
    fun uploadKeepsItsOriginalApiWhenServerChangesBetweenStages() = runTest {
        lateinit var client: ApiClient
        val paths = mutableListOf<String>()
        val engine = MockEngine { req ->
            assertEquals("original.example", req.url.host)
            assertEquals("Bearer original-key", req.headers[HttpHeaders.Authorization])
            paths += req.url.encodedPath
            val body = when {
                req.url.encodedPath.endsWith("/initiate") -> {
                    client.setBaseUrl("https://other.example/api/")
                    client.setApiKey("other-key")
                    """{"state":"completed","existing_file":{"mfid":"file-id","filename":"image.jpg"}}"""
                }
                req.url.encodedPath.endsWith("/ingest") -> "{}"
                else -> error("Unexpected upload stage")
            }
            respond(body, headers = headersOf(HttpHeaders.ContentType, "application/json"))
        }
        client = ApiClient.withEngine(engine)
        client.setBaseUrl("https://original.example/api/")
        client.setApiKey("original-key")
        assertIs<DatasetFileUploadResult.Success>(DatasetFileUploader(client).upload(request(asThumbnail = false)))
        assertEquals(2, paths.size)
    }

    @Test
    fun largePartSizeDoesNotOverflowTheSliceCount() = runTest {
        val api = FakeDatasetFileUploadApi(initiateResult = ApiResult.Success(
            MultipartStatus(uploadId = "upload-id", partSize = Int.MAX_VALUE.toLong())
        ))
        assertIs<DatasetFileUploadResult.Success>(DatasetFileUploader.createForTest(api).upload(request(asThumbnail = false)))
        assertEquals(listOf(MultipartPartRequest(1, crc32cBase64(byteArrayOf(1, 2, 3)))), api.signedPartRequests.single())
    }

    @Test
    fun completesEveryUploadStage() = runTest {
        val api = FakeDatasetFileUploadApi()
        val result = DatasetFileUploader.createForTest(api).upload(request())

        val success = assertIs<DatasetFileUploadResult.Success>(result)
        assertEquals("upload-id", success.checkpoint.uploadId)
        assertEquals("file-id", success.checkpoint.fileMfid)
        assertEquals(true, success.checkpoint.ingestionRequested)
        assertEquals(true, success.checkpoint.thumbnailCreated)
        assertEquals(listOf("initiate", "signParts", "uploadPart:1", "complete", "ingestion", "thumbnail"), api.calls)
        assertEquals(crc32cBase64(byteArrayOf(1, 2, 3)), api.completedCrc32c)
    }

    @Test
    fun slicesBytesByServerPartSizeAndSignsEachPartWithCrc32c() = runTest {
        val payload = byteArrayOf(10, 20, 30, 40, 50)
        val api = FakeDatasetFileUploadApi(
            initiateResult = ApiResult.Success(
                MultipartStatus(
                    state = "uploading",
                    uploadId = "upload-id",
                    partSize = 2L,
                    partCount = 3
                )
            )
        )
        val result = DatasetFileUploader.createForTest(api).upload(
            request(bytes = payload, asThumbnail = false)
        )

        assertIs<DatasetFileUploadResult.Success>(result)
        assertEquals(
            listOf(
                MultipartPartRequest(1, crc32cBase64(byteArrayOf(10, 20))),
                MultipartPartRequest(2, crc32cBase64(byteArrayOf(30, 40))),
                MultipartPartRequest(3, crc32cBase64(byteArrayOf(50)))
            ),
            api.signedPartRequests.flatten()
        )
        assertContentEquals(byteArrayOf(10, 20), api.uploadedParts["https://gcs.example/part/1"])
        assertContentEquals(byteArrayOf(30, 40), api.uploadedParts["https://gcs.example/part/2"])
        assertContentEquals(byteArrayOf(50), api.uploadedParts["https://gcs.example/part/3"])
        assertEquals(crc32cBase64(payload), api.completedCrc32c)
    }

    @Test
    fun returnsInitiationFailureWithoutReportingSuccess() = runTest {
        val api = FakeDatasetFileUploadApi(
            initiateResult = ApiResult.Error(503, "Service unavailable")
        )
        val result = DatasetFileUploader.createForTest(api).upload(request())

        val failure = assertIs<DatasetFileUploadResult.Failure>(result)
        assertEquals(DatasetFileUploadStage.Initiation, failure.stage)
        assertEquals(listOf("initiate"), api.calls)
        assertEquals(
            "Upload failed during upload initiation: Service unavailable",
            summarizeDatasetFileUploads(listOf(result)).userMessage()
        )
    }

    @Test
    fun existingFileSkipsTransferAndCompletion() = runTest {
        val api = FakeDatasetFileUploadApi(
            initiateResult = ApiResult.Success(
                MultipartStatus(
                    state = "completed",
                    existingFile = AssociatedFile(mfid = "existing-id", filename = "image.jpg")
                )
            )
        )
        val result = DatasetFileUploader.createForTest(api).upload(request())

        val success = assertIs<DatasetFileUploadResult.Success>(result)
        assertEquals("existing-id", success.checkpoint.fileMfid)
        assertEquals(listOf("initiate", "ingestion", "thumbnail"), api.calls)
    }

    @Test
    fun retryAfterPartUploadFailureResumesAndSkipsAcknowledgedParts() = runTest {
        val payload = byteArrayOf(1, 2, 3, 4, 5, 6)
        val api = FakeDatasetFileUploadApi(
            initiateResult = ApiResult.Success(
                MultipartStatus(
                    state = "uploading",
                    uploadId = "upload-id",
                    partSize = 2L,
                    partCount = 3
                )
            ),
            failOnPartUrl = "https://gcs.example/part/2"
        )
        val uploader = DatasetFileUploader.createForTest(api)
        val firstResult = assertIs<DatasetFileUploadResult.Failure>(
            uploader.upload(request(bytes = payload, asThumbnail = false))
        )
        assertEquals(DatasetFileUploadStage.Transfer, firstResult.stage)
        assertEquals("upload-id", firstResult.checkpoint.uploadId)
        assertEquals(2L, firstResult.checkpoint.partSize)

        api.calls.clear()
        api.signedPartRequests.clear()
        api.failOnPartUrl = null
        api.statusPages = mapOf(
            null to MultipartStatus(
                state = "uploading",
                uploadId = "upload-id",
                partSize = 2L,
                partCount = 3,
                parts = listOf(UploadedPart(partNumber = 1, size = 2L, etag = "etag-1")),
                nextPartNumberMarker = 1
            ),
            1 to MultipartStatus(
                state = "uploading",
                uploadId = "upload-id",
                partSize = 2L,
                partCount = 3,
                parts = listOf(UploadedPart(partNumber = 2, size = 2L, etag = "etag-2")),
                nextPartNumberMarker = null
            )
        )

        val retryResult = uploader.upload(
            request(bytes = payload, asThumbnail = false, checkpoint = firstResult.checkpoint)
        )

        val success = assertIs<DatasetFileUploadResult.Success>(retryResult)
        assertEquals("file-id", success.checkpoint.fileMfid)
        assertEquals(
            listOf("getStatus:null", "getStatus:1", "signParts", "uploadPart:3", "complete", "ingestion"),
            api.calls
        )
        assertEquals(
            listOf(MultipartPartRequest(3, crc32cBase64(byteArrayOf(5, 6)))),
            api.signedPartRequests.single()
        )
    }

    @Test
    fun retryAfterExpiredSessionClearsUploadIdCheckpoint() = runTest {
        val api = FakeDatasetFileUploadApi(
            statusPages = mapOf(
                null to MultipartStatus(
                    state = "expired",
                    uploadId = "upload-id",
                    failureCode = "session_expired"
                )
            )
        )
        val uploader = DatasetFileUploader.createForTest(api)
        val result = assertIs<DatasetFileUploadResult.Failure>(
            uploader.upload(
                request(checkpoint = DatasetFileUploadCheckpoint(uploadId = "upload-id", partSize = 4L))
            )
        )

        assertEquals(DatasetFileUploadStage.Transfer, result.stage)
        assertNull(result.checkpoint.idempotencyKey)
        assertNull(result.checkpoint.uploadId)
        assertNull(result.checkpoint.partSize)
    }

    @Test
    fun retryAfterInitiationFailureReusesIdempotencyKey() = runTest {
        val api = FakeDatasetFileUploadApi(
            initiateResult = ApiResult.Error(503, "Service unavailable")
        )
        val uploader = DatasetFileUploader.createForTest(api)
        val firstFailure = assertIs<DatasetFileUploadResult.Failure>(uploader.upload(request()))
        val firstKey = kotlin.test.assertNotNull(firstFailure.checkpoint.idempotencyKey)

        api.initiateResult = ApiResult.Success(
            MultipartStatus(
                state = "uploading",
                uploadId = "upload-id",
                partSize = 8L * 1024L * 1024L,
                partCount = 1
            )
        )
        val retrySuccess = assertIs<DatasetFileUploadResult.Success>(
            uploader.upload(request(checkpoint = firstFailure.checkpoint))
        )
        assertEquals(firstKey, retrySuccess.checkpoint.idempotencyKey)
        assertEquals<List<String?>>(listOf(firstKey, firstKey), api.idempotencyKeys)
    }

    @Test
    fun crc32cBase64MatchesStandardTestVectors() {
        assertEquals("AAAAAA==", crc32cBase64(byteArrayOf()))
        assertEquals("4waSgw==", crc32cBase64("123456789".encodeToByteArray()))
        assertEquals("ipE2qg==", crc32cBase64(ByteArray(32) { 0 }))
        assertEquals("YqirQw==", crc32cBase64(ByteArray(32) { 0xFF.toByte() }))
        assertEquals("Rt15Tg==", crc32cBase64(ByteArray(32) { it.toByte() }))
    }

    @Test
    fun retryResumesAfterCompletedIngestion() = runTest {
        val api = FakeDatasetFileUploadApi(
            thumbnailResult = ApiResult.Error(500, "Thumbnail failed")
        )
        val uploader = DatasetFileUploader.createForTest(api)
        val firstResult = assertIs<DatasetFileUploadResult.Failure>(uploader.upload(request()))

        api.calls.clear()
        api.thumbnailResult = ApiResult.Success(Thumbnail(thumbnailB64 = "encoded"))
        val retryResult = uploader.upload(request(checkpoint = firstResult.checkpoint))

        assertIs<DatasetFileUploadResult.Success>(retryResult)
        assertEquals(listOf("thumbnail"), api.calls)
    }

    @Test
    fun endToEndMultipartUploadThroughApiClient() = runTest {
        val payload = byteArrayOf(7, 8, 9)
        val expectedCrc = crc32cBase64(payload)
        val engine = MockEngine { req ->
            when {
                req.url.encodedPath == "/api/datasets/dataset-id/upload/multipart/initiate" -> {
                    assertEquals("Bearer test-key", req.headers[HttpHeaders.Authorization])
                    kotlin.test.assertNotNull(req.headers["Idempotency-Key"])
                    respond(
                        content = """{"state":"uploading","upload_protocol":"xml-multipart-signed-v1","upload_id":"u-1","part_size":8388608,"part_count":1,"parts":[]}""",
                        status = HttpStatusCode.OK,
                        headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())
                    )
                }
                req.url.encodedPath == "/api/datasets/dataset-id/upload/multipart/u-1/parts" -> {
                    assertEquals("Bearer test-key", req.headers[HttpHeaders.Authorization])
                    respond(
                        content = """{"parts":[{"part_number":1,"url":"https://storage.example/put-part-1","headers":{"x-goog-hash":"crc32c=$expectedCrc"},"offset":0,"size":3,"expires_at":"2026-10-19T12:00:00Z"}]}""",
                        status = HttpStatusCode.OK,
                        headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())
                    )
                }
                req.url.host == "storage.example" && req.url.encodedPath == "/put-part-1" -> {
                    assertNull(req.headers[HttpHeaders.Authorization])
                    assertEquals("crc32c=$expectedCrc", req.headers["x-goog-hash"])
                    respond(content = "", status = HttpStatusCode.OK)
                }
                req.url.encodedPath == "/api/datasets/dataset-id/upload/multipart/complete" -> {
                    assertEquals("Bearer test-key", req.headers[HttpHeaders.Authorization])
                    respond(
                        content = """{"mfid":"file-mfid-1","filename":"image.jpg","storage_backend":"gcs","size":3,"sha256_hash":"hash","etag":"\"etag-1\""}""",
                        status = HttpStatusCode.OK,
                        headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())
                    )
                }
                req.url.encodedPath == "/api/files/file-mfid-1/ingest" -> {
                    assertEquals("Bearer test-key", req.headers[HttpHeaders.Authorization])
                    assertEquals("ApiUploadIngestor", req.url.parameters["ingestion_class"])
                    respond(
                        content = """{"status":"queued"}""",
                        status = HttpStatusCode.OK,
                        headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())
                    )
                }
                else -> error("Unexpected request: ${req.method.value} ${req.url}")
            }
        }
        val apiClient = ApiClient.withEngine(engine).apply {
            setApiKey("test-key")
            setBaseUrl("https://example.test/api/")
        }

        val result = DatasetFileUploader(apiClient).upload(
            request(bytes = payload, asThumbnail = false)
        )

        val success = assertIs<DatasetFileUploadResult.Success>(result)
        assertEquals("file-mfid-1", success.checkpoint.fileMfid)
        assertEquals(true, success.checkpoint.ingestionRequested)
    }

    @Test
    fun endToEndFileReplaceUploadThroughApiClient() = runTest {
        val payload = byteArrayOf(4, 5, 6)
        val expectedCrc = crc32cBase64(payload)
        val engine = MockEngine { req ->
            when {
                req.url.encodedPath == "/api/files/existing-file-mfid/upload/multipart/initiate" -> {
                    assertEquals("Bearer test-key", req.headers[HttpHeaders.Authorization])
                    assertEquals("\"etag-old\"", req.headers[HttpHeaders.IfMatch])
                    kotlin.test.assertNotNull(req.headers["Idempotency-Key"])
                    respond(
                        content = """{"state":"uploading","upload_protocol":"xml-multipart-signed-v1","upload_id":"u-replace-1","part_size":8388608,"part_count":1,"parts":[]}""",
                        status = HttpStatusCode.OK,
                        headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())
                    )
                }
                req.url.encodedPath == "/api/datasets/dataset-id/upload/multipart/u-replace-1/parts" -> {
                    respond(
                        content = """{"parts":[{"part_number":1,"url":"https://storage.example/put-part-replace","headers":{"x-goog-hash":"crc32c=$expectedCrc"},"offset":0,"size":3,"expires_at":"2026-10-19T12:00:00Z"}]}""",
                        status = HttpStatusCode.OK,
                        headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())
                    )
                }
                req.url.host == "storage.example" && req.url.encodedPath == "/put-part-replace" -> {
                    assertNull(req.headers[HttpHeaders.Authorization])
                    assertEquals("crc32c=$expectedCrc", req.headers["x-goog-hash"])
                    respond(content = "", status = HttpStatusCode.OK)
                }
                req.url.encodedPath == "/api/datasets/dataset-id/upload/multipart/complete" -> {
                    respond(
                        content = """{"mfid":"existing-file-mfid","filename":"image.jpg","storage_backend":"gcs","size":3,"sha256_hash":"hash","etag":"\"etag-new\""}""",
                        status = HttpStatusCode.OK,
                        headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())
                    )
                }
                req.url.encodedPath == "/api/files/existing-file-mfid/ingest" -> {
                    respond(
                        content = """{"status":"queued"}""",
                        status = HttpStatusCode.OK,
                        headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())
                    )
                }
                else -> error("Unexpected request: ${req.method.value} ${req.url}")
            }
        }
        val apiClient = ApiClient.withEngine(engine).apply {
            setApiKey("test-key")
            setBaseUrl("https://example.test/api/")
        }

        val result = DatasetFileUploader(apiClient).upload(
            request(bytes = payload, asThumbnail = false).copy(
                replaceFileMfid = "existing-file-mfid",
                ifMatchEtag = "\"etag-old\""
            )
        )

        val success = assertIs<DatasetFileUploadResult.Success>(result)
        assertEquals("existing-file-mfid", success.checkpoint.fileMfid)
        assertEquals(true, success.checkpoint.ingestionRequested)
    }

    @Test
    fun summarizesPartialSuccess() {
        val failure = DatasetFileUploadResult.Failure(
            DatasetFileUploadStage.Transfer,
            "Network error",
            DatasetFileUploadCheckpoint()
        )
        val summary = summarizeDatasetFileUploads(
            listOf(
                DatasetFileUploadResult.Success(DatasetFileUploadCheckpoint(fileMfid = "file-id")),
                failure
            )
        )

        assertEquals(1, summary.successfulCount)
        assertEquals(1, summary.failedCount)
        assertEquals("1 uploaded, 1 failed. Retry remaining.", summary.userMessage())
    }

    private fun request(
        bytes: ByteArray = byteArrayOf(1, 2, 3),
        asThumbnail: Boolean = true,
        checkpoint: DatasetFileUploadCheckpoint = DatasetFileUploadCheckpoint()
    ) = DatasetFileUploadRequest(
        datasetUuid = "dataset-id",
        filename = "image.jpg",
        bytes = bytes,
        sha256 = "hash",
        asThumbnail = asThumbnail,
        thumbnailBase64 = "encoded",
        checkpoint = checkpoint
    )
}

private class FakeDatasetFileUploadApi(
    var initiateResult: ApiResult<MultipartStatus> = ApiResult.Success(
        MultipartStatus(
            state = "uploading",
            uploadId = "upload-id",
            partSize = 8L * 1024L * 1024L,
            partCount = 1
        )
    ),
    var statusPages: Map<Int?, MultipartStatus> = emptyMap(),
    var failOnPartUrl: String? = null,
    private val completeResult: ApiResult<AssociatedFile> = ApiResult.Success(
        AssociatedFile(mfid = "file-id", filename = "image.jpg")
    ),
    private val ingestionResult: ApiResult<JsonObject> = ApiResult.Success(JsonObject(emptyMap())),
    var thumbnailResult: ApiResult<Thumbnail> = ApiResult.Success(Thumbnail(thumbnailB64 = "encoded"))
) : DatasetFileUploadApi {
    val calls = mutableListOf<String>()
    val idempotencyKeys = mutableListOf<String?>()
    val signedPartRequests = mutableListOf<List<MultipartPartRequest>>()
    val uploadedParts = mutableMapOf<String, ByteArray>()
    var completedCrc32c: String? = null

    override suspend fun initiate(
        datasetUuid: String,
        filename: String,
        size: Long,
        sha256: String,
        idempotencyKey: String?
    ): ApiResult<MultipartStatus> {
        calls += "initiate"
        idempotencyKeys += idempotencyKey
        return initiateResult
    }

    override suspend fun getStatus(
        datasetUuid: String,
        uploadId: String,
        partNumberMarker: Int?
    ): ApiResult<MultipartStatus> {
        calls += "getStatus:$partNumberMarker"
        val status = statusPages[partNumberMarker]
            ?: MultipartStatus(state = "uploading", uploadId = uploadId)
        return ApiResult.Success(status)
    }

    override suspend fun signParts(
        datasetUuid: String,
        uploadId: String,
        parts: List<MultipartPartRequest>
    ): ApiResult<SignedPartsResponse> {
        calls += "signParts"
        signedPartRequests += parts
        return ApiResult.Success(
            SignedPartsResponse(
                parts = parts.map { req ->
                    SignedPart(
                        partNumber = req.partNumber,
                        url = "https://gcs.example/part/${req.partNumber}",
                        headers = mapOf("x-goog-hash" to "crc32c=${req.crc32c}"),
                        offset = 0L,
                        size = 0L,
                        expiresAt = "2026-10-19T12:00:00Z"
                    )
                }
            )
        )
    }

    override suspend fun uploadPart(
        signedUrl: String,
        bytes: ByteArray,
        headers: Map<String, String>
    ): ApiResult<Unit> {
        val partNum = signedUrl.substringAfterLast('/')
        calls += "uploadPart:$partNum"
        if (signedUrl == failOnPartUrl) {
            return ApiResult.Error(503, "Part upload failed")
        }
        uploadedParts[signedUrl] = bytes
        return ApiResult.Success(Unit)
    }

    override suspend fun complete(
        datasetUuid: String,
        uploadId: String,
        sha256: String,
        crc32c: String
    ): ApiResult<AssociatedFile> {
        calls += "complete"
        completedCrc32c = crc32c
        return completeResult
    }

    override suspend fun requestIngestion(fileMfid: String): ApiResult<JsonObject> {
        calls += "ingestion"
        return ingestionResult
    }

    override suspend fun addThumbnail(
        datasetUuid: String,
        request: ThumbnailCreateRequest
    ): ApiResult<Thumbnail> {
        calls += "thumbnail"
        return thumbnailResult
    }
}
