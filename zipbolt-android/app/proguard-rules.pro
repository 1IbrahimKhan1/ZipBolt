# Preserve JNI bridge methods and models from R8/ProGuard shrinking
-keep class com.zipbolt.app.ZipBoltBridge { *; }
-keep class com.zipbolt.app.ArchiveEntryModel { *; }
-keep class com.zipbolt.app.ChecksumsModel { *; }
-keep class com.zipbolt.app.SecurityFindingModel { *; }
-keep class com.zipbolt.app.SecurityReportModel { *; }
-keep class com.zipbolt.app.SecurityPolicyModel { *; }
