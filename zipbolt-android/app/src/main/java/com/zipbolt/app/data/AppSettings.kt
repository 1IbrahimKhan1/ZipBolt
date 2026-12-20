package com.zipbolt.app.data

import android.content.Context
import android.content.SharedPreferences
import com.zipbolt.app.SecurityPolicyModel

enum class RowDensity(val id: String, val label: String, val verticalPaddingDp: Int) {
    COMPACT("compact", "Compact", 6),
    COMFORTABLE("comfortable", "Comfortable", 12),
    SPACIOUS("spacious", "Spacious", 18);

    companion object {
        fun fromId(id: String?): RowDensity =
            entries.firstOrNull { it.id == id } ?: COMFORTABLE
    }
}

enum class SortMode(val id: String, val label: String) {
    NAME("name", "Name"),
    SIZE("size", "Size"),
    TYPE("type", "Type");

    companion object {
        fun fromId(id: String?): SortMode =
            entries.firstOrNull { it.id == id } ?: NAME
    }
}

data class CompressionFormatOption(
    val id: String,
    val label: String,
    val extension: String,
    val maxLevel: Int,
    val supportsPassword: Boolean
)

val SUPPORTED_FORMATS = listOf(
    CompressionFormatOption("zip_deflate", "ZIP (Deflate)", "zip", 9, true),
    CompressionFormatOption("zip_store", "ZIP (Store - Fastest)", "zip", 0, true),
    CompressionFormatOption("zip_zstd", "ZIP (Zstd)", "zip", 21, true),
    CompressionFormatOption("tar.zst", "TAR.ZST (Fastest Ratio)", "tar.zst", 21, false),
    CompressionFormatOption("tar.gz", "TAR.GZ (Gzip)", "tar.gz", 9, false),
    CompressionFormatOption("tar.bz2", "TAR.BZ2 (Bzip2)", "tar.bz2", 9, false),
    CompressionFormatOption("tar.xz", "TAR.XZ (Max Ratio)", "tar.xz", 9, false),
    CompressionFormatOption("tar", "TAR (Uncompressed)", "tar", 0, false),
    CompressionFormatOption("7z", "7Z (7-Zip)", "7z", 9, true)
)

data class AppSettingsState(
    val themeId: String = "dark_obsidian",
    val useDynamicColor: Boolean = false,
    val customAccentHex: String = "",
    val density: RowDensity = RowDensity.COMFORTABLE,
    val fontScale: Float = 1.0f,
    val showHidden: Boolean = false,
    val foldersFirst: Boolean = true,
    val sortMode: SortMode = SortMode.NAME,
    val sortAscending: Boolean = true,
    val defaultFormatId: String = "zip_deflate",
    val defaultLevel: Int = 6,
    val conflictPolicy: String = "overwrite",
    val extractToSubfolder: Boolean = true,
    // Security Shield settings
    val preExtractScan: Boolean = true,
    val blockSymlinks: Boolean = true,
    val verifyCrcOnExtract: Boolean = true,
    val maxExtractGb: Int = 16,
    val maxCompressionRatio: Int = 100
) {
    fun toSecurityPolicy(): SecurityPolicyModel = SecurityPolicyModel(
        maxTotalBytes = maxExtractGb.toLong().coerceAtLeast(1L) * 1024L * 1024L * 1024L,
        maxSingleFileBytes = 4L * 1024L * 1024L * 1024L,
        maxEntries = 100_000,
        maxCompressionRatio = maxCompressionRatio.toDouble().coerceAtLeast(10.0),
        blockSymlinks = blockSymlinks,
        verifyCrcOnExtract = verifyCrcOnExtract
    )
}

class AppSettingsStore(context: Context) {
    private val prefs: SharedPreferences =
        context.getSharedPreferences("zipbolt_settings", Context.MODE_PRIVATE)

    fun load(): AppSettingsState = AppSettingsState(
        themeId = prefs.getString("theme_id", "dark_obsidian") ?: "dark_obsidian",
        useDynamicColor = prefs.getBoolean("use_dynamic_color", false),
        customAccentHex = prefs.getString("custom_accent_hex", "") ?: "",
        density = RowDensity.fromId(prefs.getString("density", "comfortable")),
        fontScale = prefs.getFloat("font_scale", 1.0f),
        showHidden = prefs.getBoolean("show_hidden", false),
        foldersFirst = prefs.getBoolean("folders_first", true),
        sortMode = SortMode.fromId(prefs.getString("sort_mode", "name")),
        sortAscending = prefs.getBoolean("sort_ascending", true),
        defaultFormatId = prefs.getString("default_format_id", "zip_deflate") ?: "zip_deflate",
        defaultLevel = prefs.getInt("default_level", 6),
        conflictPolicy = prefs.getString("conflict_policy", "overwrite") ?: "overwrite",
        extractToSubfolder = prefs.getBoolean("extract_to_subfolder", true),
        preExtractScan = prefs.getBoolean("pre_extract_scan", true),
        blockSymlinks = prefs.getBoolean("block_symlinks", true),
        verifyCrcOnExtract = prefs.getBoolean("verify_crc_on_extract", true),
        maxExtractGb = prefs.getInt("max_extract_gb", 16),
        maxCompressionRatio = prefs.getInt("max_compression_ratio", 100)
    )

    fun save(state: AppSettingsState) {
        prefs.edit()
            .putString("theme_id", state.themeId)
            .putBoolean("use_dynamic_color", state.useDynamicColor)
            .putString("custom_accent_hex", state.customAccentHex)
            .putString("density", state.density.id)
            .putFloat("font_scale", state.fontScale)
            .putBoolean("show_hidden", state.showHidden)
            .putBoolean("folders_first", state.foldersFirst)
            .putString("sort_mode", state.sortMode.id)
            .putBoolean("sort_ascending", state.sortAscending)
            .putString("default_format_id", state.defaultFormatId)
            .putInt("default_level", state.defaultLevel)
            .putString("conflict_policy", state.conflictPolicy)
            .putBoolean("extract_to_subfolder", state.extractToSubfolder)
            .putBoolean("pre_extract_scan", state.preExtractScan)
            .putBoolean("block_symlinks", state.blockSymlinks)
            .putBoolean("verify_crc_on_extract", state.verifyCrcOnExtract)
            .putInt("max_extract_gb", state.maxExtractGb)
            .putInt("max_compression_ratio", state.maxCompressionRatio)
            .apply()
    }
}
