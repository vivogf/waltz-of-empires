package io.github.ray.greatpowers.shared.model

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonEncoder
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

/** Output of `LegalOrders`. Every root-to-leaf path of [tree] is one legal order. */
@Serializable
data class OrderTreeDto(
    val nation: String,
    val phase: PhaseDto,
    val maxOrders: Int,
    val mustDisband: Int,
    val tree: OrderNode,
) {
    /** All legal orders as token lists, in tree order (keys are sorted by the core). */
    fun paths(): List<List<String>> = tree.paths()
}

/** One level of the order tree: token → subtree. A leaf has no children. */
@Serializable(with = OrderNodeSerializer::class)
data class OrderNode(val children: Map<String, OrderNode>) {
    val isLeaf: Boolean get() = children.isEmpty()

    operator fun get(token: String): OrderNode? = children[token]

    fun paths(): List<List<String>> {
        val out = mutableListOf<List<String>>()
        fun walk(node: OrderNode, prefix: List<String>) {
            for ((token, child) in node.children) {
                val path = prefix + token
                if (child.isLeaf) out += path else walk(child, path)
            }
        }
        walk(this, emptyList())
        return out
    }
}

/** The tree is a recursive JSON object, so it is mapped through [JsonObject]. */
object OrderNodeSerializer : KSerializer<OrderNode> {
    override val descriptor: SerialDescriptor = JsonObject.serializer().descriptor

    override fun deserialize(decoder: Decoder): OrderNode {
        val input = decoder as? JsonDecoder ?: throw SerializationException("OrderNode needs JSON")
        return fromJson(input.decodeJsonElement().jsonObject)
    }

    override fun serialize(encoder: Encoder, value: OrderNode) {
        val output = encoder as? JsonEncoder ?: throw SerializationException("OrderNode needs JSON")
        output.encodeJsonElement(toJson(value))
    }

    private fun fromJson(obj: JsonObject): OrderNode =
        OrderNode(obj.mapValues { (_, v) -> fromJson(v.jsonObject) })

    private fun toJson(node: OrderNode): JsonObject =
        JsonObject(node.children.mapValues { (_, v) -> toJson(v) })
}

/** Input of `Submit`. */
@Serializable
data class SubmitRequest(val orders: List<List<String>>)

/** Output of `Submit`. */
@Serializable
data class SubmitResultDto(
    val results: List<OrderResultDto>,
    val accepted: Int,
)

@Serializable
data class OrderResultDto(
    val order: List<String>,
    val ok: Boolean,
    val error: String? = null,
)
