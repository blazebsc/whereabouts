package app.paralino.desktop.ui

import app.paralino.core.logg
import org.freedesktop.dbus.DBusPath
import org.freedesktop.dbus.Struct
import org.freedesktop.dbus.annotations.DBusInterfaceName
import org.freedesktop.dbus.annotations.DBusBoundProperty
import org.freedesktop.dbus.annotations.DBusProperty
import org.freedesktop.dbus.annotations.Position
import org.freedesktop.dbus.connections.impl.DBusConnection
import org.freedesktop.dbus.connections.impl.DBusConnectionBuilder
import org.freedesktop.dbus.interfaces.DBusInterface
import org.freedesktop.dbus.messages.DBusSignal
import org.freedesktop.dbus.types.UInt32
import org.freedesktop.dbus.types.Variant
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream

/**
 * StatusNotifierItem tray icon: clicking it raises the window (and
 * second-instance launches signal it via Activate). Hiding the
 * window to tray is intentionally NOT done — setVisible/iconify
 * segfaults in X11 with the MapLibre AWT canvas hosted (verified
 * on niri/XWayland); close exits as a normal desktop app.
 *
 * Best-effort: any failure just means no tray icon.
 */
object DesktopTray {

    @Volatile
    var active: Boolean = false
        private set

    @Volatile
    private var onToggleRef: (() -> Unit)? = null

    @Volatile
    private var onQuitRef: (() -> Unit)? = null

    private var connection: DBusConnection? = null

    fun install(onToggle: () -> Unit, onQuit: () -> Unit): Boolean {
        onToggleRef = onToggle
        onQuitRef = onQuit
        return try {
            val conn = DBusConnectionBuilder.forSessionBus().withShared(false).build()
            connection = conn
            conn.exportObject(ITEM_PATH, TrayItem())
            conn.addSigHandler(TrayItemSignals.Activate::class.java) { onToggleRef?.invoke() }
            conn.addSigHandler(TrayItemSignals.SecondaryActivate::class.java) { onToggleRef?.invoke() }
            val watcher = conn.getRemoteObject(
                WATCHER_NAME, WATCHER_PATH, StatusNotifierWatcher::class.java,
            )
            // Register this connection's unique bus name; hosts probe
            // the item object at ITEM_PATH on it (SNI spec).
            watcher.RegisterStatusNotifierItem(conn.uniqueName)
            active = true
            logg.i("tray", "StatusNotifierItem registered")
            true
        } catch (e: Throwable) {
            logg.w("tray", "Tray registration failed (${e.message}), close will exit")
            e.printStackTrace()
            false
        }
    }

    @DBusInterfaceName("org.kde.StatusNotifierItem")
    internal interface TrayActivator : DBusInterface {
        fun Activate(x: Int, y: Int)
    }

    /**
     * Second-instance path: ask the running instance (found via the
     * watcher registry) to show its window, then exit. Best-effort.
     */
    fun signalExistingInstance(): Boolean = try {
        val conn = DBusConnectionBuilder.forSessionBus().withShared(false).build()
        try {
            val props = conn.getRemoteObject(
                WATCHER_NAME, WATCHER_PATH,
                org.freedesktop.dbus.interfaces.Properties::class.java,
            )
            val itemsVariant: Variant<*> = props.Get(WATCHER_NAME, "RegisteredStatusNotifierItems")
            val items = itemsVariant.value as? List<*>
            val match = items?.firstOrNull { name ->
                runCatching {
                    val itemProps = conn.getRemoteObject(
                        name as String, ITEM_PATH,
                        org.freedesktop.dbus.interfaces.Properties::class.java,
                    )
                    val idVariant: Variant<*> =
                        itemProps.Get("org.kde.StatusNotifierItem", "Id")
                    idVariant.value == "app.paralino.desktop"
                }.getOrDefault(false)
            }
            if (match != null) {
                conn.getRemoteObject(match as String, ITEM_PATH, TrayActivator::class.java)
                    .Activate(0, 0)
                true
            } else {
                false
            }
        } finally {
            runCatching { conn.close() }
        }
    } catch (e: Throwable) {
        false
    }

    private const val WATCHER_NAME = "org.kde.StatusNotifierWatcher"
    private const val WATCHER_PATH = "/StatusNotifierWatcher"
    private const val ITEM_PATH = "/StatusNotifierItem"

    @DBusInterfaceName("org.kde.StatusNotifierWatcher")
    internal interface StatusNotifierWatcher : DBusInterface {
        fun RegisterStatusNotifierItem(service: String)
    }

    // Signals nested in the annotated interface, mirroring the
    // GeoClue2 client pattern that dbus-java matches reliably.
    @DBusInterfaceName("org.kde.StatusNotifierItem")
    internal interface TrayItemSignals : DBusInterface {
        class Activate(path: String, val x: Int, val y: Int) :
            DBusSignal(path, x, y)

        class SecondaryActivate(path: String, val x: Int, val y: Int) :
            DBusSignal(path, x, y)
    }

    class IconPixmap(
        @field:Position(0) val width: Int,
        @field:Position(1) val height: Int,
        @field:Position(2) val data: ByteArray,
    ) : Struct()

    class ToolTip(
        @field:Position(0) val title: String,
        @field:Position(1) val iconName: String,
        @field:Position(2) val iconPixmapData: List<IconPixmap>,
        @field:Position(3) val text: String,
        @field:Position(4) val subText: String,
    ) : Struct()

    @DBusInterfaceName("org.kde.StatusNotifierItem")
    internal class TrayItem : DBusInterface {

        override fun getObjectPath(): String = ITEM_PATH

        @DBusBoundProperty(name = "Category", type = String::class, access = DBusProperty.Access.READ)
        fun getcategory(): String = "ApplicationStatus"

        @DBusBoundProperty(name = "Id", type = String::class, access = DBusProperty.Access.READ)
        fun getidProp(): String = "app.paralino.desktop"

        @DBusBoundProperty(name = "Title", type = String::class, access = DBusProperty.Access.READ)
        fun gettitle(): String = "Paralino"

        @DBusBoundProperty(name = "Status", type = String::class, access = DBusProperty.Access.READ)
        fun getstatus(): String = "Active"

        @DBusBoundProperty(name = "IconName", type = String::class, access = DBusProperty.Access.READ)
        fun geticonName(): String = "app.paralino.desktop"

        @DBusBoundProperty(name = "OverlayIconName", type = String::class, access = DBusProperty.Access.READ)
        fun getoverlayIconName(): String = ""

        @DBusBoundProperty(name = "AttentionIconName", type = String::class, access = DBusProperty.Access.READ)
        fun getattentionIconName(): String = ""

        @DBusBoundProperty(name = "IconPixmap", type = List::class, access = DBusProperty.Access.READ)
        fun geticonPixmap(): List<IconPixmap> = listOf(iconPixmap())

        @DBusBoundProperty(name = "OverlayIconPixmap", type = List::class, access = DBusProperty.Access.READ)
        fun getoverlayIconPixmap(): List<IconPixmap> = emptyList()

        @DBusBoundProperty(name = "AttentionIconPixmap", type = List::class, access = DBusProperty.Access.READ)
        fun getattentionIconPixmap(): List<IconPixmap> = emptyList()

        @DBusBoundProperty(name = "ToolTip", type = ToolTip::class, access = DBusProperty.Access.READ)
        fun gettoolTip(): ToolTip = ToolTip(
            title = "Paralino",
            iconName = "",
            iconPixmapData = emptyList(),
            text = "Paralino — location sharing",
            subText = "",
        )

        @DBusBoundProperty(name = "ItemIsEnabled", type = Boolean::class, access = DBusProperty.Access.READ)
        fun getitemIsEnabled(): Boolean = true

        // SNI method some hosts call instead of the Activate signal
        fun Activate(x: Int, y: Int) {
            onToggleRef?.invoke()
        }

        fun SecondaryActivate(x: Int, y: Int) {
            onToggleRef?.invoke()
        }

        fun ContextMenu(x: Int, y: Int) = Unit

        fun Scroll(delta: Int, orientation: String) = Unit
    }

    private fun iconPixmap(): IconPixmap {
        // 32x32 ARGB: simple flame glyph (orange diamond over a dark
        // disc) so the icon renders without a theme icon.
        val size = 32
        val img = BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB)
        val g = img.createGraphics()
        g.color = java.awt.Color(0x202226)
        g.fillOval(1, 1, size - 2, size - 2)
        g.color = java.awt.Color(0xFF8C1A)
        val xs = intArrayOf(16, 23, 19, 16, 13, 9)
        val ys = intArrayOf(5, 18, 27, 29, 27, 18)
        g.fillPolygon(xs, ys, xs.size)
        g.color = java.awt.Color(0xFFD23F)
        g.fillOval(13, 18, 6, 8)
        g.dispose()
        val baos = ByteArrayOutputStream()
        for (y in 0 until size) {
            for (x in 0 until size) {
                val argb = img.getRGB(x, y)
                baos.write((argb shr 16) and 0xFF)
                baos.write((argb shr 8) and 0xFF)
                baos.write(argb and 0xFF)
                baos.write((argb ushr 24) and 0xFF)
            }
        }
        return IconPixmap(size, size, baos.toByteArray())
    }
}
