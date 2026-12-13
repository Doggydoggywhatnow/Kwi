// Port of App/MessageDisplay.swift: alerts, action sheets and flash messages.

package app.kwi.ui

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import app.kwi.util.MainThread
import app.kwi.util.tr

class AlertAction(val title: String, val style: Style = Style.default, val handler: (() -> Unit)? = null) {
    enum class Style { default, cancel, destructive }
}

object MessageDisplay {
    var activity: Activity? = null

    /** Flash label support, installed by the main screen */
    var flashHandler: ((String?, String) -> Unit)? = null

    fun flashMessage(title: String?, message: String) {
        MainThread.run { flashHandler?.invoke(title, message) }
    }

    fun showAlert(title: String, message: String?) {
        presentAlert(title, message, listOf(AlertAction(tr("OK"), AlertAction.Style.cancel)))
    }

    fun presentError(title: String?, error: Throwable, flash: Boolean) {
        val text = error.message ?: error.toString()
        if (flash) flashMessage(title, text) else showAlert(title ?: tr("Error"), text)
    }

    fun showInternalError(error: Throwable, context: String?) {
        showAlert(tr("Internal error"), (context?.let { "$it: " } ?: "") + (error.message ?: error.toString()))
    }

    /** UIAlertController(preferredStyle: .alert) */
    fun presentAlert(title: String?, message: String?, actions: List<AlertAction>) {
        val act = activity ?: return
        MainThread.run {
            val b = AlertDialog.Builder(act)
            title?.let { b.setTitle(it) }
            message?.let { b.setMessage(it) }
            val cancel = actions.firstOrNull { it.style == AlertAction.Style.cancel }
            val others = actions.filter { it !== cancel }
            if (others.size <= 2) {
                others.getOrNull(0)?.let { a -> b.setPositiveButton(a.title) { _, _ -> a.handler?.invoke() } }
                others.getOrNull(1)?.let { a -> b.setNeutralButton(a.title) { _, _ -> a.handler?.invoke() } }
                cancel?.let { a -> b.setNegativeButton(a.title) { _, _ -> a.handler?.invoke() } }
                b.setOnCancelListener { cancel?.handler?.invoke() }
                b.show()
            } else {
                presentActionSheet(title, message, actions)
            }
        }
    }

    /** UIAlertController(preferredStyle: .actionSheet) */
    fun presentActionSheet(title: String?, message: String?, actions: List<AlertAction>) {
        val act = activity ?: return
        MainThread.run {
            val cancel = actions.firstOrNull { it.style == AlertAction.Style.cancel }
            val items = actions.filter { it !== cancel }
            val b = AlertDialog.Builder(act)
            val header = listOfNotNull(title, message).joinToString("\n")
            if (header.isNotEmpty()) b.setTitle(header)
            b.setItems(items.map { it.title }.toTypedArray()) { _, which -> items[which].handler?.invoke() }
            cancel?.let { a -> b.setNegativeButton(a.title) { _, _ -> a.handler?.invoke() } }
            b.setOnCancelListener { cancel?.handler?.invoke() }
            b.show()
        }
    }

    // MARK: clipboard (UIPasteboard)

    var clipboardText: String?
        get() {
            val cm = activity?.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return null
            val clip = cm.primaryClip ?: return null
            if (clip.itemCount == 0) return null
            return clip.getItemAt(0).coerceToText(activity).toString()
        }
        set(value) {
            val cm = activity?.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
            cm.setPrimaryClip(ClipData.newPlainText("tags", value ?: ""))
        }
}
