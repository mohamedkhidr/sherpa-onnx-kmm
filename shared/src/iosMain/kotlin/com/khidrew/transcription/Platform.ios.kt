package com.khidrew.transcription

import platform.UIKit.UIDevice

class IosPlatform : Platform {
    override val name: String = "iOS ${UIDevice.currentDevice.systemName} ${UIDevice.currentDevice.systemVersion}"
}

actual fun getPlatform(): Platform = IosPlatform()
