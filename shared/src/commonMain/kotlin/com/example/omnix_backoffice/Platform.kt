package com.example.omnix_backoffice

interface Platform {
    val name: String
}

expect fun getPlatform(): Platform