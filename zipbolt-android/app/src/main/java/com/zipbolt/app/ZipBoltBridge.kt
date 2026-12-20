package com.zipbolt.app

import org.json.JSONArray
import org.json.JSONObject

data class ArchiveEntryModel(
    val path: String,
    val isDir: Boolean,
    val size: Long,
    val compressedSize: Long,
    val encrypted: Boolean,
    val crc32: Long?,
    val modified: String?
)

data class ChecksumsModel(
    val crc32: String,
    val sha256: String
)

data class SecurityPolicyModel(
    val maxTotalBytes: Long = 16L * 1024 * 1024 * 1024,
    val maxSingleFileBytes: Long = 4L * 1024 * 1024 * 1024,
    val maxEntries: Int = 100_000,
    val maxCompressionRatio: Double = 100.0,
    val blockSymlinks: Boolean = true,
    val verifyCrcOnExtract: Boolean = true
) {
    fun toJson(): String = JSONObject()
        .put("max_total_bytes", maxTotalBytes)
        .put("max_single_file_bytes", maxSingleFileBytes)
        .put("max_entries", maxEntries)
        .put("max_compression_ratio", maxCompressionRatio)
        .put("block_symlinks", blockSymlinks)
        .put("verify_crc_on_extract", verifyCrcOnExtract)
        .toString()
}

data class SecurityFindingModel(
    val severity: String,
    val entryPath: String,
    val reason: String
)

data class SecurityReportModel(
    val overallRisk: String,
    val totalEntries: Int,
    val totalUnpackedBytes: Long,
    val totalPackedBytes: Long,
    val overallRatio: Double,
    val encryptedCount: Int,
    val findings: List<SecurityFindingModel>,
    val safeToExtract: Boolean
)

object ZipBoltBridge {
    init {
        System.loadLibrary("zipbolt_core")
    }

    external fun engineVersion(): String
    private external fun cancelOperationNative()
    private external fun detectFormatNative(path: String): String
    private external fun listArchiveNative(path: String, password: String): String
    private external fun scanArchiveNative(path: String, password: String, securityPolicyJson: String): String
    private external fun extractArchiveNative(
        archivePath: String,
        destDir: String,
        password: String,
        conflictPolicy: String,
        securityPolicyJson: String
    ): String
    private external fun createArchiveNative(
        sourcesJson: String,
        outputPath: String,
        formatId: String,
        level: Int,
        password: String,
        cacheDir: String
    ): String
    private external fun testArchiveNative(archivePath: String, password: String): String
    private external fun fileChecksumsNative(path: String): String
    private external fun splitFileNative(inputPath: String, partSizeBytes: Long): String
    private external fun joinFilesNative(firstPartPath: String, outputPath: String): String

    fun cancelOperation() {
        runCatching { cancelOperationNative() }
    }

    fun detectFormat(path: String): String? {
        val obj = JSONObject(detectFormatNative(path))
        return if (obj.optBoolean("ok") && !obj.isNull("data")) obj.getString("data") else null
    }

    fun listArchive(path: String, password: String = ""): Result<List<ArchiveEntryModel>> = runCatching {
        val obj = JSONObject(listArchiveNative(path, password))
        if (!obj.optBoolean("ok")) error(obj.optString("error", "Failed to read archive"))
        val arr = obj.getJSONArray("data")
        List(arr.length()) { i ->
            val e = arr.getJSONObject(i)
            ArchiveEntryModel(
                path = e.getString("path"),
                isDir = e.getBoolean("is_dir"),
                size = e.getLong("size"),
                compressedSize = e.getLong("compressed_size"),
                encrypted = e.getBoolean("encrypted"),
                crc32 = if (e.isNull("crc32")) null else e.getLong("crc32"),
                modified = if (e.isNull("modified")) null else e.getString("modified")
            )
        }
    }

    fun scanArchive(
        path: String,
        password: String = "",
        policy: SecurityPolicyModel = SecurityPolicyModel()
    ): Result<SecurityReportModel> = runCatching {
        val obj = JSONObject(scanArchiveNative(path, password, policy.toJson()))
        if (!obj.optBoolean("ok")) error(obj.optString("error", "Security scan failed"))
        val d = obj.getJSONObject("data")
        val fArr = d.getJSONArray("findings")
        val findings = List(fArr.length()) { i ->
            val f = fArr.getJSONObject(i)
            SecurityFindingModel(
                severity = f.getString("severity"),
                entryPath = f.getString("entry_path"),
                reason = f.getString("reason")
            )
        }
        SecurityReportModel(
            overallRisk = d.getString("overall_risk"),
            totalEntries = d.getInt("total_entries"),
            totalUnpackedBytes = d.getLong("total_unpacked_bytes"),
            totalPackedBytes = d.getLong("total_packed_bytes"),
            overallRatio = d.getDouble("overall_ratio"),
            encryptedCount = d.getInt("encrypted_count"),
            findings = findings,
            safeToExtract = d.getBoolean("safe_to_extract")
        )
    }

    fun extractArchive(
        archivePath: String,
        destDir: String,
        password: String = "",
        conflictPolicy: String = "overwrite",
        securityPolicy: SecurityPolicyModel = SecurityPolicyModel()
    ): Result<String> = runCatching {
        val obj = JSONObject(
            extractArchiveNative(archivePath, destDir, password, conflictPolicy, securityPolicy.toJson())
        )
        if (!obj.optBoolean("ok")) error(obj.optString("error", "Extraction failed"))
        obj.getString("data")
    }

    fun createArchive(
        sources: List<String>,
        outputPath: String,
        formatId: String,
        level: Int,
        password: String = "",
        cacheDir: String = ""
    ): Result<String> = runCatching {
        val jsonSources = JSONArray(sources).toString()
        val obj = JSONObject(createArchiveNative(jsonSources, outputPath, formatId, level, password, cacheDir))
        if (!obj.optBoolean("ok")) error(obj.optString("error", "Compression failed"))
        obj.getString("data")
    }

    fun testArchive(archivePath: String, password: String = ""): Result<String> = runCatching {
        val obj = JSONObject(testArchiveNative(archivePath, password))
        if (!obj.optBoolean("ok")) error(obj.optString("error", "Integrity test failed"))
        obj.getString("data")
    }

    fun fileChecksums(path: String): Result<ChecksumsModel> = runCatching {
        val obj = JSONObject(fileChecksumsNative(path))
        if (!obj.optBoolean("ok")) error(obj.optString("error", "Checksum failed"))
        val data = obj.getJSONObject("data")
        ChecksumsModel(
            crc32 = data.getString("crc32"),
            sha256 = data.getString("sha256")
        )
    }

    fun splitFile(inputPath: String, partSizeBytes: Long): Result<List<String>> = runCatching {
        val obj = JSONObject(splitFileNative(inputPath, partSizeBytes))
        if (!obj.optBoolean("ok")) error(obj.optString("error", "Split failed"))
        val arr = obj.getJSONArray("data")
        List(arr.length()) { arr.getString(it) }
    }

    fun joinFiles(firstPartPath: String, outputPath: String): Result<String> = runCatching {
        val obj = JSONObject(joinFilesNative(firstPartPath, outputPath))
        if (!obj.optBoolean("ok")) error(obj.optString("error", "Join failed"))
        obj.getString("data")
    }
}
