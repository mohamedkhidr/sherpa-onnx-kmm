package com.khidrew.transcription

interface Platform {
    val name: String
}

expect fun getPlatform(): Platform