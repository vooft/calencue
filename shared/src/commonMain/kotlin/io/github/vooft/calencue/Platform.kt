package io.github.vooft.calencue

interface Platform {
    val name: String
}

expect fun getPlatform(): Platform