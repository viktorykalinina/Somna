package app.somna.sync

internal const val DIARY_SCOPE = "https://www.googleapis.com/auth/drive.appdata"

internal fun hasDiaryScope(scopes: Collection<String>): Boolean =
    DIARY_SCOPE in scopes || "https://www.googleapis.com/auth/drive.appfolder" in scopes

internal fun accountInitial(diary: String?, sharing: String?): String? =
    (diary ?: sharing)?.trim()?.firstOrNull()?.uppercaseChar()?.toString()
