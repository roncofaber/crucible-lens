package crucible.lens.data.upload

import crucible.lens.data.api.ApiClient
import crucible.lens.data.api.ApiResult
import crucible.lens.data.api.CrucibleApiService
import crucible.lens.data.model.AssociatedFile
import crucible.lens.data.model.MultipartPartRequest
import crucible.lens.data.model.MultipartStatus
import crucible.lens.data.model.SignedPartsResponse
import crucible.lens.data.model.Thumbnail
import crucible.lens.data.model.ThumbnailCreateRequest
import crucible.lens.data.util.crc32cBase64
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.JsonObject

data class DatasetFileAttachment(
    val bytes: ByteArray,
    val filename: String,
    val asThumbnail: Boolean
)

data class DatasetFileUploadCheckpoint(
    val idempotencyKey: String? = null,
    val uploadId: String? = null,
    val partSize: Long? = null,
    val fileMfid: String? = null,
    val ingestionRequested: Boolean = false,
    val thumbnailCreated: Boolean = false
)

data class DatasetFileUploadRequest(
    val datasetUuid: String,
    val filename: String,
    val bytes: ByteArray,
    val sha256: String,
    val asThumbnail: Boolean,
    val thumbnailBase64: String,
    val replaceFileMfid: String? = null,
    val ifMatchEtag: String? = null,
    val checkpoint: DatasetFileUploadCheckpoint = DatasetFileUploadCheckpoint()
)

enum class DatasetFileUploadStage(val displayName: String) {
    Initiation("upload initiation"),
    Transfer("file transfer"),
    Completion("upload completion"),
    Ingestion("ingestion"),
    Thumbnail("thumbnail creation")
}

sealed interface DatasetFileUploadResult {
    data class Success(val checkpoint: DatasetFileUploadCheckpoint) : DatasetFileUploadResult
    data class Failure(
        val stage: DatasetFileUploadStage,
        val message: String,
        val checkpoint: DatasetFileUploadCheckpoint
    ) : DatasetFileUploadResult
}

data class DatasetFileUploadSummary(
    val successfulCount: Int,
    val failures: List<DatasetFileUploadResult.Failure>
) {
    val failedCount: Int get() = failures.size
    val allSucceeded: Boolean get() = failures.isEmpty()

    fun userMessage(): String = when {
        allSucceeded && successfulCount == 1 -> "File uploaded"
        allSucceeded -> "$successfulCount files uploaded"
        successfulCount == 0 -> {
            val firstFailure = failures.first()
            "Upload failed during ${firstFailure.stage.displayName}: ${firstFailure.message}"
        }
        else -> "$successfulCount uploaded, $failedCount failed. Retry remaining."
    }
}

fun summarizeDatasetFileUploads(results: List<DatasetFileUploadResult>): DatasetFileUploadSummary =
    DatasetFileUploadSummary(
        successfulCount = results.count { it is DatasetFileUploadResult.Success },
        failures = results.filterIsInstance<DatasetFileUploadResult.Failure>()
    )

internal interface DatasetFileUploadApi {
    suspend fun initiate(
        datasetUuid: String,
        filename: String,
        size: Long,
        sha256: String,
        idempotencyKey: String? = null
    ): ApiResult<MultipartStatus>

    suspend fun initiateReplace(
        fileMfid: String,
        size: Long,
        sha256: String,
        ifMatch: String? = null,
        idempotencyKey: String? = null
    ): ApiResult<MultipartStatus> = ApiResult.Error(501, "Not implemented")

    suspend fun getStatus(
        datasetUuid: String,
        uploadId: String,
        partNumberMarker: Int? = null
    ): ApiResult<MultipartStatus>

    suspend fun signParts(
        datasetUuid: String,
        uploadId: String,
        parts: List<MultipartPartRequest>
    ): ApiResult<SignedPartsResponse>

    suspend fun uploadPart(
        signedUrl: String,
        bytes: ByteArray,
        headers: Map<String, String>
    ): ApiResult<Unit>

    suspend fun complete(
        datasetUuid: String,
        uploadId: String,
        sha256: String,
        crc32c: String
    ): ApiResult<AssociatedFile>

    suspend fun requestIngestion(fileMfid: String): ApiResult<JsonObject>
    suspend fun addThumbnail(datasetUuid: String, request: ThumbnailCreateRequest): ApiResult<Thumbnail>
}

private class ApiDatasetFileUploadApi(private val service: CrucibleApiService) : DatasetFileUploadApi {
    override suspend fun initiate(
        datasetUuid: String,
        filename: String,
        size: Long,
        sha256: String,
        idempotencyKey: String?
    ) = service.initiateMultipartUpload(datasetUuid, filename, size, sha256, idempotencyKey)

    override suspend fun initiateReplace(
        fileMfid: String,
        size: Long,
        sha256: String,
        ifMatch: String?,
        idempotencyKey: String?
    ) = service.initiateFileReplaceMultipartUpload(fileMfid, size, sha256, ifMatch, idempotencyKey)

    override suspend fun getStatus(
        datasetUuid: String,
        uploadId: String,
        partNumberMarker: Int?
    ) = service.getMultipartUploadStatus(datasetUuid, uploadId, partNumberMarker)

    override suspend fun signParts(
        datasetUuid: String,
        uploadId: String,
        parts: List<MultipartPartRequest>
    ) = service.signMultipartUploadParts(datasetUuid, uploadId, parts)

    override suspend fun uploadPart(
        signedUrl: String,
        bytes: ByteArray,
        headers: Map<String, String>
    ) = service.uploadSignedPartToGCS(signedUrl, bytes, headers)

    override suspend fun complete(
        datasetUuid: String,
        uploadId: String,
        sha256: String,
        crc32c: String
    ) = service.completeMultipartUpload(datasetUuid, uploadId, sha256, crc32c)

    override suspend fun requestIngestion(fileMfid: String) = service.requestIngestion(fileMfid)

    override suspend fun addThumbnail(
        datasetUuid: String,
        request: ThumbnailCreateRequest
    ) = service.addThumbnail(datasetUuid, request)
}

private class PartSlice(
    val partNumber: Int,
    val bytes: ByteArray,
    val crc32c: String
)

class DatasetFileUploader private constructor(private val apiProvider: () -> DatasetFileUploadApi) {
    constructor(apiClient: ApiClient) : this({ ApiDatasetFileUploadApi(apiClient.service) })

    suspend fun upload(request: DatasetFileUploadRequest): DatasetFileUploadResult {
        val api = apiProvider()
        var checkpoint = request.checkpoint

        if (checkpoint.fileMfid == null) {
            val uploadedParts = mutableSetOf<Int>()
            var sessionState = "uploading"

            if (checkpoint.uploadId == null) {
                val idempotencyKey = checkpoint.idempotencyKey ?: generateIdempotencyKey()
                checkpoint = checkpoint.copy(idempotencyKey = idempotencyKey)
                val initResult = if (request.replaceFileMfid != null) {
                    api.initiateReplace(
                        fileMfid = request.replaceFileMfid,
                        size = request.bytes.size.toLong(),
                        sha256 = request.sha256,
                        ifMatch = request.ifMatchEtag,
                        idempotencyKey = idempotencyKey
                    )
                } else {
                    api.initiate(
                        datasetUuid = request.datasetUuid,
                        filename = request.filename,
                        size = request.bytes.size.toLong(),
                        sha256 = request.sha256,
                        idempotencyKey = idempotencyKey
                    )
                }
                val session = when (initResult) {
                    is ApiResult.Success -> initResult.data
                    is ApiResult.Error -> return failure(DatasetFileUploadStage.Initiation, initResult, checkpoint)
                }

                val existingFile = session.existingFile
                if (existingFile != null) {
                    checkpoint = checkpoint.copy(fileMfid = existingFile.mfid)
                } else {
                    val uploadId = session.uploadId
                        ?: return invalidResponse(DatasetFileUploadStage.Initiation, checkpoint)
                    val partSize = (session.partSize ?: DEFAULT_PART_SIZE).coerceAtLeast(1L)
                    checkpoint = checkpoint.copy(uploadId = uploadId, partSize = partSize)
                    sessionState = session.state
                    session.parts.forEach { uploadedParts += it.partNumber }
                }
            } else {
                val resumeUploadId = checkpoint.uploadId
                var marker: Int? = null
                while (true) {
                    val status = when (val result = api.getStatus(request.datasetUuid, resumeUploadId, marker)) {
                        is ApiResult.Success -> result.data
                        is ApiResult.Error -> {
                            val nextCheckpoint = if (result.code in setOf(404, 409, 410)) {
                                checkpoint.copy(idempotencyKey = null, uploadId = null, partSize = null)
                            } else {
                                checkpoint
                            }
                            return failure(DatasetFileUploadStage.Transfer, result, nextCheckpoint)
                        }
                    }
                    val existingFile = status.existingFile
                    if (existingFile != null) {
                        checkpoint = checkpoint.copy(fileMfid = existingFile.mfid)
                        break
                    }
                    if (status.state !in setOf("uploading", "finalizing", "completed")) {
                        val detail = status.failureCode?.let { ": $it" }.orEmpty()
                        return DatasetFileUploadResult.Failure(
                            DatasetFileUploadStage.Transfer,
                            "Upload session is ${status.state}$detail",
                            checkpoint.copy(idempotencyKey = null, uploadId = null, partSize = null)
                        )
                    }
                    sessionState = status.state
                    val resolvedPartSize = (status.partSize ?: checkpoint.partSize ?: DEFAULT_PART_SIZE).coerceAtLeast(1L)
                    checkpoint = checkpoint.copy(partSize = resolvedPartSize)
                    status.parts.forEach { uploadedParts += it.partNumber }
                    marker = status.nextPartNumberMarker
                    if (marker == null || status.state != "uploading") break
                }
            }

            if (checkpoint.fileMfid == null) {
                val uploadId = requireNotNull(checkpoint.uploadId)
                val partSize = (checkpoint.partSize ?: DEFAULT_PART_SIZE)
                    .coerceIn(1L, Int.MAX_VALUE.toLong())
                    .toInt()

                if (sessionState == "uploading") {
                    val remainingSlices = sliceParts(request.bytes, partSize)
                        .filter { it.partNumber !in uploadedParts }

                    for (batch in remainingSlices.chunked(SIGN_BATCH_SIZE)) {
                        val signedResponse = when (
                            val result = api.signParts(
                                request.datasetUuid,
                                uploadId,
                                batch.map { MultipartPartRequest(partNumber = it.partNumber, crc32c = it.crc32c) }
                            )
                        ) {
                            is ApiResult.Success -> result.data
                            is ApiResult.Error -> return failure(DatasetFileUploadStage.Transfer, result, checkpoint)
                        }

                        val signedByNumber = signedResponse.parts.associateBy { it.partNumber }
                        if (batch.any { it.partNumber !in signedByNumber }) {
                            return invalidResponse(DatasetFileUploadStage.Transfer, checkpoint)
                        }

                        for (uploadGroup in batch.chunked(MAX_CONCURRENT_PARTS)) {
                            val results = coroutineScope {
                                uploadGroup.map { slice ->
                                    val signed = requireNotNull(signedByNumber[slice.partNumber])
                                    async { api.uploadPart(signed.url, slice.bytes, signed.headers) }
                                }.awaitAll()
                            }
                            val firstError = results.filterIsInstance<ApiResult.Error>().firstOrNull()
                            if (firstError != null) {
                                return failure(DatasetFileUploadStage.Transfer, firstError, checkpoint)
                            }
                        }
                    }
                }

                val fullCrc32c = crc32cBase64(request.bytes)
                when (val result = api.complete(request.datasetUuid, uploadId, request.sha256, fullCrc32c)) {
                    is ApiResult.Success -> checkpoint = checkpoint.copy(fileMfid = result.data.mfid)
                    is ApiResult.Error -> return failure(DatasetFileUploadStage.Completion, result, checkpoint)
                }
            }
        }

        val fileMfid = requireNotNull(checkpoint.fileMfid)
        if (!checkpoint.ingestionRequested) {
            when (val result = api.requestIngestion(fileMfid)) {
                is ApiResult.Success -> checkpoint = checkpoint.copy(ingestionRequested = true)
                is ApiResult.Error -> return failure(DatasetFileUploadStage.Ingestion, result, checkpoint)
            }
        }

        if (request.asThumbnail && !checkpoint.thumbnailCreated) {
            val thumbnail = ThumbnailCreateRequest(
                thumbnailName = request.filename,
                thumbnailB64str = request.thumbnailBase64
            )
            when (val result = api.addThumbnail(request.datasetUuid, thumbnail)) {
                is ApiResult.Success -> checkpoint = checkpoint.copy(thumbnailCreated = true)
                is ApiResult.Error -> return failure(DatasetFileUploadStage.Thumbnail, result, checkpoint)
            }
        }

        return DatasetFileUploadResult.Success(checkpoint)
    }

    private fun sliceParts(bytes: ByteArray, partSize: Int): List<PartSlice> {
        if (bytes.isEmpty()) {
            return listOf(PartSlice(partNumber = 1, bytes = bytes, crc32c = crc32cBase64(bytes)))
        }
        val partCount = ((bytes.size.toLong() + partSize - 1) / partSize).toInt()
        return (1..partCount).map { partNumber ->
            val start = (partNumber - 1) * partSize
            val end = minOf(start.toLong() + partSize, bytes.size.toLong()).toInt()
            val slice = bytes.copyOfRange(start, end)
            PartSlice(
                partNumber = partNumber,
                bytes = slice,
                crc32c = crc32cBase64(slice)
            )
        }
    }

    private fun failure(
        stage: DatasetFileUploadStage,
        result: ApiResult.Error,
        checkpoint: DatasetFileUploadCheckpoint
    ) = DatasetFileUploadResult.Failure(stage, result.message, checkpoint)

    private fun invalidResponse(
        stage: DatasetFileUploadStage,
        checkpoint: DatasetFileUploadCheckpoint
    ) = DatasetFileUploadResult.Failure(stage, "Server returned an incomplete upload session", checkpoint)

    @OptIn(kotlin.uuid.ExperimentalUuidApi::class)
    private fun generateIdempotencyKey(): String = kotlin.uuid.Uuid.random().toHexString()

    internal companion object {
        const val DEFAULT_PART_SIZE: Long = 8L * 1024L * 1024L
        const val SIGN_BATCH_SIZE: Int = 32
        const val MAX_CONCURRENT_PARTS: Int = 4

        fun createForTest(api: DatasetFileUploadApi) = DatasetFileUploader { api }
    }
}
