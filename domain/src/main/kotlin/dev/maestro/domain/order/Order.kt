package dev.maestro.domain.order

@JvmInline
value class OrderId(val value: String) {
    init {
        require(value.isNotBlank()) { "An order id cannot be blank" }
    }

    override fun toString() = value
}

@JvmInline
value class OrderStatus(val value: String) {
    init {
        require(value.isNotBlank()) { "An order status cannot be blank" }
    }

    override fun toString() = value

    companion object {
        val CREATED = OrderStatus("CREEE")
    }
}

@JvmInline
value class AttributeName(val value: String) {
    init {
        require(value.isNotBlank()) { "An attribute name cannot be blank" }
    }

    override fun toString() = value
}

/**
 * Maestro's own copy of the order (hypothesis Q-08). Attributes stay generic so that
 * adding a partner or a workflow never requires a code change.
 */
data class Order(
    val id: OrderId,
    val status: OrderStatus,
    val attributes: Map<AttributeName, String>,
) {
    fun attribute(name: AttributeName): String? = attributes[name]

    fun withStatus(newStatus: OrderStatus): Order = copy(status = newStatus)

    companion object {
        fun create(
            id: OrderId,
            attributes: Map<AttributeName, String>,
        ) = Order(id, OrderStatus.CREATED, attributes)
    }
}
