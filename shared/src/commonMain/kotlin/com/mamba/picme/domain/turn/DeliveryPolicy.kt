package com.mamba.picme.domain.turn

data class DeliveryPolicy private constructor(
    val allowedSlots: List<String>,
) {
    init {
        require(allowedSlots.isNotEmpty()) { "DeliveryPolicy requires at least one slot" }
        require(allowedSlots.distinct() == allowedSlots) { "DeliveryPolicy slots must be unique" }
    }

    companion object {
        fun singleSlot(slot: String): DeliveryPolicy = DeliveryPolicy(listOf(slot))

        fun slots(orderedSlots: List<String>): DeliveryPolicy = DeliveryPolicy(orderedSlots)
    }
}
