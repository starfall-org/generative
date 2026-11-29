package org.starfall.generative.features.home.shared.model

internal data class WorkspaceDirectory(val name: String, val path: String)

internal data class WorkspaceDirectoryListing(val path: String, val children: List<WorkspaceDirectory>)

private val windowsDrive = Regex("^[A-Za-z]:[/\\\\]")

private fun workspaceSeparator(path: String): Char = when {
    path.startsWith("\\\\") -> '\\'
    windowsDrive.containsMatchIn(path) -> path[2]
    else -> '/'
}

internal fun parentWorkspacePath(path: String): String? {
    val separator = workspaceSeparator(path)
    val trimmed = path.trimEnd(separator)
    val lastSeparator = trimmed.lastIndexOf(separator)
    if (lastSeparator < 0) return null
    if (path.startsWith("\\\\") && trimmed.count { it == '\\' } <= 3) return null
    return if (lastSeparator == 0 || (lastSeparator == 2 && windowsDrive.containsMatchIn(path))) {
        trimmed.take(lastSeparator + 1)
    } else trimmed.substring(0, lastSeparator)
}

internal fun workspaceChildPath(parent: String, child: String): String {
    val separator = workspaceSeparator(parent)
    if (child.startsWith('/') || child.startsWith("\\\\") || windowsDrive.containsMatchIn(child)) return child
    return parent.trimEnd(separator) + separator + child
}

internal fun workspacePathName(path: String): String {
    val separator = workspaceSeparator(path)
    return path.trimEnd(separator).substringAfterLast(separator).ifEmpty { path }
}
