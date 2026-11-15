package com.dawoyan.roomik.core

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

object PlanJson {
    private val json = Json { ignoreUnknownKeys = true; prettyPrint = true; encodeDefaults = true; coerceInputValues = true }

    fun encode(plan: Plan): String = json.encodeToString(plan)
    fun decode(text: String): Plan = json.decodeFromString(Plan.serializer(), text)
}
