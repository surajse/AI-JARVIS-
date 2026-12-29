package com.example.brain

import java.util.concurrent.ConcurrentHashMap

class SessionScratchpad {
    private val memory = ConcurrentHashMap<String, String>()

    fun put(key: String, value: String) {
        memory[key] = value
    }

    fun get(key: String): String? = memory[key]

    fun snapshot(): Map<String, String> = memory.toMap()

    fun clear() {
        memory.clear()
    }
}
