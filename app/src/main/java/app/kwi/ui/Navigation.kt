// A minimal navigation stack and modal presenter, standing in for UINavigationController
// and UIViewController.present()

package app.kwi.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import java.util.concurrent.atomic.AtomicInteger

class Page(val content: @Composable (NavStack) -> Unit) {
    val id = nextId.incrementAndGet()

    private companion object {
        val nextId = AtomicInteger(0)
    }
}

class NavStack(root: Page) {
    val pages = mutableStateListOf(root)
    /** Called when back is pressed on the root page */
    var onBackAtRoot: (() -> Unit)? = null
    private var pushDirection = 1
    val direction get() = pushDirection

    fun push(page: Page) {
        pushDirection = 1
        pages.add(page)
    }

    fun push(content: @Composable (NavStack) -> Unit) = push(Page(content))

    fun pop() {
        if (pages.size > 1) {
            pushDirection = -1
            pages.removeAt(pages.size - 1)
        }
    }

    fun popToRoot() {
        pushDirection = -1
        while (pages.size > 1) pages.removeAt(pages.size - 1)
    }

    fun replaceRoot(page: Page) {
        pages.clear()
        pages.add(page)
    }

    val top: Page get() = pages.last()
}

@Composable
fun NavHost(stack: NavStack, modifier: Modifier = Modifier) {
    BackHandler(enabled = stack.pages.size > 1 || stack.onBackAtRoot != null) {
        if (stack.pages.size > 1) stack.pop() else stack.onBackAtRoot?.invoke()
    }
    val holder = rememberSaveableStateHolder()
    AnimatedContent(
        targetState = stack.top,
        transitionSpec = {
            val d = stack.direction
            slideInHorizontally(tween(250)) { w -> d * w } togetherWith slideOutHorizontally(tween(250)) { w -> -d * w / 3 }
        },
        modifier = modifier,
        label = "nav",
    ) { page ->
        holder.SaveableStateProvider(page.id) {
            Box(Modifier.fillMaxSize().background(Kwi.colors.groupedBackground)) {
                page.content(stack)
            }
        }
    }
}

/** A modal screen presented over the map */
class Modal(val content: @Composable (dismiss: () -> Unit) -> Unit) {
    val id = nextId.incrementAndGet()

    private companion object {
        val nextId = AtomicInteger(0)
    }
}

object Modals {
    val stack = mutableStateListOf<Modal>()

    fun present(content: @Composable (dismiss: () -> Unit) -> Unit): Modal {
        val m = Modal(content)
        stack.add(m)
        return m
    }

    /** Present a navigation stack whose root is the given page; back on the root dismisses */
    fun presentNav(root: @Composable (NavStack, dismiss: () -> Unit) -> Unit): Modal {
        lateinit var modal: Modal
        modal = present { dismiss ->
            val nav = androidx.compose.runtime.remember {
                NavStack(Page { n -> root(n, dismiss) }).also { it.onBackAtRoot = dismiss }
            }
            NavHost(nav, Modifier.fillMaxSize())
        }
        return modal
    }

    fun dismiss(modal: Modal) {
        stack.remove(modal)
    }

    fun dismissAll() = stack.clear()
}

@Composable
fun ModalHost() {
    for (m in Modals.stack.toList()) {
        androidx.compose.runtime.key(m.id) {
            Box(Modifier.fillMaxSize().background(Kwi.colors.groupedBackground)) {
                m.content { Modals.dismiss(m) }
            }
        }
    }
}
