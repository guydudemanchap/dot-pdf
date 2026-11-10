package app.dotpdf.util

/**
 * Lets the reader take the volume keys while a PDF is open.
 * The handler gets +1 for Volume down and -1 for Volume up, and returns true if it used the press.
 */
object VolumeKeys {
    @Volatile
    var handler: ((Int) -> Boolean)? = null

    fun handle(step: Int): Boolean = handler?.invoke(step) ?: false
}
