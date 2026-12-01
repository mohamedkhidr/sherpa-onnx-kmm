package com.khidrew.transcription.platform

import androidx.compose.runtime.Composable
import kotlinx.cinterop.ExperimentalForeignApi
import platform.Foundation.NSDocumentDirectory
import platform.Foundation.NSFileManager
import platform.Foundation.NSString
import platform.Foundation.NSURL
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.NSUserDomainMask
import platform.Foundation.create
import platform.Foundation.writeToFile
import platform.UIKit.UIApplication
import platform.UIKit.UIDocumentPickerDelegateProtocol
import platform.UIKit.UIDocumentPickerViewController
import platform.UIKit.UIViewController
import platform.UniformTypeIdentifiers.UTTypeAudio
import platform.UniformTypeIdentifiers.UTTypeFolder
import platform.UniformTypeIdentifiers.UTTypeMovie
import platform.darwin.NSObject

private var activePickerDelegate: NSObject? = null

@OptIn(ExperimentalForeignApi::class)
private fun topViewController(): UIViewController? {
    val root = UIApplication.sharedApplication.keyWindow?.rootViewController
    var current = root
    while (current?.presentedViewController != null) {
        current = current.presentedViewController
    }
    return current
}

@Composable
actual fun rememberMediaFilePicker(onPicked: (PickedMediaFile?) -> Unit): () -> Unit {
    return {
        val picker = UIDocumentPickerViewController(
            forOpeningContentTypes = listOf(UTTypeAudio, UTTypeMovie),
            asCopy = true
        )
        val delegate = object : NSObject(), UIDocumentPickerDelegateProtocol {
            override fun documentPicker(
                controller: UIDocumentPickerViewController,
                didPickDocumentsAtURLs: List<*>
            ) {
                activePickerDelegate = null
                val url = didPickDocumentsAtURLs.firstOrNull() as? NSURL
                val path = url?.path
                val name = url?.lastPathComponent ?: "audio.wav"
                onPicked(if (path != null) PickedMediaFile(path = path, name = name) else null)
            }

            override fun documentPickerWasCancelled(controller: UIDocumentPickerViewController) {
                activePickerDelegate = null
                onPicked(null)
            }
        }
        activePickerDelegate = delegate
        picker.delegate = delegate
        topViewController()?.presentViewController(picker, animated = true, completion = null)
            ?: onPicked(null)
    }
}

@Composable
actual fun rememberDirectoryPicker(onPicked: (String?) -> Unit): () -> Unit {
    return {
        val picker = UIDocumentPickerViewController(
            forOpeningContentTypes = listOf(UTTypeFolder),
            asCopy = false
        )
        val delegate = object : NSObject(), UIDocumentPickerDelegateProtocol {
            override fun documentPicker(
                controller: UIDocumentPickerViewController,
                didPickDocumentsAtURLs: List<*>
            ) {
                activePickerDelegate = null
                val url = didPickDocumentsAtURLs.firstOrNull() as? NSURL
                url?.startAccessingSecurityScopedResource()
                onPicked(url?.path)
            }

            override fun documentPickerWasCancelled(controller: UIDocumentPickerViewController) {
                activePickerDelegate = null
                onPicked(null)
            }
        }
        activePickerDelegate = delegate
        picker.delegate = delegate
        topViewController()?.presentViewController(picker, animated = true, completion = null)
            ?: onPicked(null)
    }
}

@OptIn(ExperimentalForeignApi::class)
actual fun saveReportFile(fileName: String, content: String): String? {
    val fm = NSFileManager.defaultManager
    val docs = fm.URLsForDirectory(NSDocumentDirectory, NSUserDomainMask).firstOrNull() as? NSURL
        ?: return null
    val reportsDir = "${docs.path}/reports"
    fm.createDirectoryAtPath(reportsDir, withIntermediateDirectories = true, attributes = null, error = null)
    val path = "$reportsDir/$fileName"
    val nsContent = NSString.create(string = content)
    return if (nsContent.writeToFile(path, atomically = true, encoding = NSUTF8StringEncoding, error = null)) {
        path
    } else null
}
