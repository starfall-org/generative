package org.starfall.generative.features.machines.shared.model

internal data class TerminalSessionRow(
    val id: String,
    val title: String?,
    val subtitle: String?,
    val attached: Boolean,
    val running: Boolean,
)
