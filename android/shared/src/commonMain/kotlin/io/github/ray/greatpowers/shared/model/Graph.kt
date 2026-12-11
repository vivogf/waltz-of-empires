package io.github.ray.greatpowers.shared.model

import kotlinx.serialization.Serializable

/** Output of `GraphJSON`. */
@Serializable
data class GraphDto(
    val variant: String,
    val nations: List<String>,
    val nodes: List<GraphNodeDto>,
    val edges: List<GraphEdgeDto>,
    val scs: List<String>,
    val homeSCs: Map<String, List<String>>,
    val startUnits: List<UnitDto>,
)

/** `kind`: land, coastal, sea, or coast (a coast sub-node such as `stp/nc`). */
@Serializable
data class GraphNodeDto(
    val id: String,
    val province: String,
    val kind: String,
    val name: String,
    val sc: Boolean,
)

@Serializable
data class GraphEdgeDto(
    val from: String,
    val to: String,
    val flags: List<String>,
)
