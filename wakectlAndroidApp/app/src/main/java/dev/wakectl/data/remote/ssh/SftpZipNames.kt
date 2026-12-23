package dev.wakectl.data.remote.ssh

internal fun sftpZipFolderName(path: String): String =
    path.trimEnd('/').substringAfterLast('/').takeIf(::isZipPathSegment) ?: "SFTP"

internal fun isZipPathSegment(name: String): Boolean =
    name.trimEnd(' ', '.').isNotEmpty() && name.none { it in "/\\:\u0000" }
