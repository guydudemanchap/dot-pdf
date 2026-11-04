package app.dotpdf.util

import android.content.Context
import android.os.Bundle
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.print.PageRange
import android.print.PrintAttributes
import android.print.PrintDocumentAdapter
import android.print.PrintDocumentInfo
import android.print.PrintManager
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream

/** Hands the PDF to Android's print screen: any printer, or Save as PDF. */
fun printPdf(context: Context, file: File, name: String): Boolean {
    val pm = context.getSystemService(Context.PRINT_SERVICE) as? PrintManager ?: return false
    val jobName = stripPdf(name).ifBlank { "Dot PDF" }
    val adapter = object : PrintDocumentAdapter() {
        override fun onLayout(
            oldAttributes: PrintAttributes?,
            newAttributes: PrintAttributes?,
            cancellationSignal: CancellationSignal?,
            callback: LayoutResultCallback?,
            extras: Bundle?,
        ) {
            if (cancellationSignal?.isCanceled == true) {
                callback?.onLayoutCancelled()
                return
            }
            val info = PrintDocumentInfo.Builder(ensurePdf(jobName))
                .setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT)
                .build()
            callback?.onLayoutFinished(info, true)
        }

        override fun onWrite(
            pages: Array<out PageRange>?,
            destination: ParcelFileDescriptor?,
            cancellationSignal: CancellationSignal?,
            callback: WriteResultCallback?,
        ) {
            val dest = destination ?: run {
                callback?.onWriteFailed("No destination")
                return
            }
            try {
                FileInputStream(file).use { input ->
                    FileOutputStream(dest.fileDescriptor).use { output -> input.copyTo(output) }
                }
                callback?.onWriteFinished(arrayOf(PageRange.ALL_PAGES))
            } catch (e: Exception) {
                callback?.onWriteFailed(e.message)
            }
        }
    }
    return try {
        pm.print(jobName, adapter, null)
        true
    } catch (_: Exception) {
        false
    }
}
