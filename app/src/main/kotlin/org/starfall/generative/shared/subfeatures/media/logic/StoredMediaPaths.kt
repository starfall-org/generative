package org.starfall.generative.shared.subfeatures.media.logic

internal fun isTransientStorageName(name: String): Boolean =
    name.endsWith(".part") || name.endsWith(".spill")

internal fun isStoredMediaPath(path: String): Boolean =
    path.split('/').all { name ->
        name.isNotBlank() && name != "." && name != ".." &&
            '\\' !in name && '\u0000' !in name && !isTransientStorageName(name)
    }
