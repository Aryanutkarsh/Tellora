package com.tellora.android.helper

import android.annotation.SuppressLint
import android.app.Application
import android.app.Instrumentation
import android.content.AttributionSource
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ApplicationInfo
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.hardware.input.InputManager
import android.os.Build
import android.os.Process
import android.util.Log
import android.view.InputEvent
import android.view.Surface

/**
 * What the helper needs from Android's hidden APIs, as the shell user.
 *
 * `app_process` starts a bare runtime: no application, no context. This sets up
 * just enough of an ActivityThread for system services to accept calls from
 * "com.android.shell", which holds the permissions remote control needs
 * (CAPTURE_VIDEO_OUTPUT, ADD_TRUSTED_DISPLAY, INJECT_EVENTS).
 *
 * The technique follows scrcpy (Genymobile, Apache-2.0); see android/NOTICE.
 */
@SuppressLint("PrivateApi", "DiscouragedPrivateApi", "BlockedPrivateApi", "SoonBlockedPrivateApi", "StaticFieldLeak")
internal object ShellEnvironment {

    const val TAG = "TelloraHelper"
    const val SHELL_PACKAGE = "com.android.shell"

    lateinit var context: Context
        private set

    /** Must run on the main thread after `Looper.prepareMainLooper()`. */
    fun init() {
        val activityThreadClass = Class.forName("android.app.ActivityThread")
        val ctor = activityThreadClass.getDeclaredConstructor().apply { isAccessible = true }
        val activityThread = ctor.newInstance()
        activityThreadClass.getDeclaredField("sCurrentActivityThread").apply { isAccessible = true }.set(null, activityThread)
        activityThreadClass.getDeclaredField("mSystemThread").apply { isAccessible = true }.setBoolean(activityThread, true)

        // Samsung's DisplayManagerGlobal asks ActivityThread for its configuration (scrcpy #4467).
        if (Build.VERSION.SDK_INT >= 31) {
            tryOrLog("configuration controller") {
                val controllerClass = Class.forName("android.app.ConfigurationController")
                val internalClass = Class.forName("android.app.ActivityThreadInternal")
                val controller = controllerClass.getDeclaredConstructor(internalClass).apply { isAccessible = true }
                    .newInstance(activityThread)
                activityThreadClass.getDeclaredField("mConfigurationController").apply { isAccessible = true }
                    .set(activityThread, controller)
            }
        }

        tryOrLog("app info") {
            val bindDataClass = Class.forName("android.app.ActivityThread\$AppBindData")
            val bindData = bindDataClass.getDeclaredConstructor().apply { isAccessible = true }.newInstance()
            val info = ApplicationInfo().apply { packageName = SHELL_PACKAGE }
            bindDataClass.getDeclaredField("appInfo").apply { isAccessible = true }.set(bindData, info)
            activityThreadClass.getDeclaredField("mBoundApplication").apply { isAccessible = true }.set(activityThread, bindData)
        }

        val systemContext = activityThreadClass.getDeclaredMethod("getSystemContext").invoke(activityThread) as Context
        context = ShellContext(systemContext)

        tryOrLog("app context") {
            val app = Instrumentation.newApplication(Application::class.java, context)
            activityThreadClass.getDeclaredField("mInitialApplication").apply { isAccessible = true }.set(activityThread, app)
        }
    }

    private inline fun tryOrLog(what: String, block: () -> Unit) {
        try {
            block()
        } catch (e: Throwable) {
            Log.w(TAG, "Setup step '$what' skipped: $e")
        }
    }

    /** A context that says it is the shell package, for permission checks in system services. */
    private class ShellContext(base: Context) : ContextWrapper(base) {
        override fun getPackageName(): String = SHELL_PACKAGE
        override fun getOpPackageName(): String = SHELL_PACKAGE
        override fun getAttributionSource(): AttributionSource =
            if (Build.VERSION.SDK_INT >= 31) {
                AttributionSource.Builder(Process.SHELL_UID).setPackageName(SHELL_PACKAGE).build()
            } else {
                super.getAttributionSource()
            }
        override fun getDeviceId(): Int = 0
        override fun getApplicationContext(): Context = this
    }

    // MARK: Displays

    class DisplaySize(val width: Int, val height: Int, val rotation: Int, val dpi: Int)

    private val displayManagerGlobal: Any by lazy {
        Class.forName("android.hardware.display.DisplayManagerGlobal").getDeclaredMethod("getInstance").invoke(null)!!
    }

    /** The logical size (rotation applied) and density of [displayId], or null if it doesn't exist. */
    fun displaySize(displayId: Int): DisplaySize? {
        val info = displayManagerGlobal.javaClass.getMethod("getDisplayInfo", Int::class.javaPrimitiveType)
            .invoke(displayManagerGlobal, displayId) ?: return null
        val c = info.javaClass
        return DisplaySize(
            width = c.getDeclaredField("logicalWidth").getInt(info),
            height = c.getDeclaredField("logicalHeight").getInt(info),
            rotation = c.getDeclaredField("rotation").getInt(info),
            dpi = c.getDeclaredField("logicalDensityDpi").getInt(info),
        )
    }

    /**
     * A virtual display that mirrors [displayId] into [surface] at [width]×[height]
     * (hidden static `DisplayManager.createVirtualDisplay(String, int, int, int, Surface)`,
     * Android 14+). No MediaProjection, so no consent dialog: the shell user
     * holds CAPTURE_VIDEO_OUTPUT.
     */
    fun mirrorDisplay(name: String, width: Int, height: Int, displayId: Int, surface: Surface): VirtualDisplay {
        val method = DisplayManager::class.java.getMethod(
            "createVirtualDisplay", String::class.java, Int::class.javaPrimitiveType, Int::class.javaPrimitiveType,
            Int::class.javaPrimitiveType, Surface::class.java,
        )
        return method.invoke(null, name, width, height, displayId, surface) as VirtualDisplay
    }

    /** A new, separate display with its own content (desktop mode). */
    fun newDisplay(name: String, width: Int, height: Int, dpi: Int, surface: Surface, flags: Int): VirtualDisplay {
        val ctor = DisplayManager::class.java.getDeclaredConstructor(Context::class.java).apply { isAccessible = true }
        val manager = ctor.newInstance(context)
        return manager.createVirtualDisplay(name, width, height, dpi, surface, flags)
            ?: throw IllegalStateException("createVirtualDisplay returned null")
    }

    // Virtual display flags (android.hardware.display.DisplayManager; the hidden ones by value).
    const val VD_PUBLIC = DisplayManager.VIRTUAL_DISPLAY_FLAG_PUBLIC
    const val VD_PRESENTATION = DisplayManager.VIRTUAL_DISPLAY_FLAG_PRESENTATION
    const val VD_OWN_CONTENT_ONLY = DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY
    const val VD_SUPPORTS_TOUCH = 1 shl 6
    const val VD_ROTATES_WITH_CONTENT = 1 shl 7
    const val VD_DESTROY_CONTENT_ON_REMOVAL = 1 shl 8
    const val VD_SHOULD_SHOW_SYSTEM_DECORATIONS = 1 shl 9
    const val VD_TRUSTED = 1 shl 10
    const val VD_OWN_DISPLAY_GROUP = 1 shl 11
    const val VD_ALWAYS_UNLOCKED = 1 shl 12
    const val VD_TOUCH_FEEDBACK_DISABLED = 1 shl 13
    const val VD_OWN_FOCUS = 1 shl 14
    const val VD_DEVICE_DISPLAY_GROUP = 1 shl 15

    /** Flags for the desktop display: a trusted, touchable display with a launcher and its own focus. */
    val DESKTOP_FLAGS = VD_PUBLIC or VD_PRESENTATION or VD_OWN_CONTENT_ONLY or VD_SUPPORTS_TOUCH or
        VD_ROTATES_WITH_CONTENT or VD_DESTROY_CONTENT_ON_REMOVAL or VD_SHOULD_SHOW_SYSTEM_DECORATIONS or
        VD_TRUSTED or VD_OWN_DISPLAY_GROUP or VD_ALWAYS_UNLOCKED or VD_TOUCH_FEEDBACK_DISABLED or
        VD_OWN_FOCUS or VD_DEVICE_DISPLAY_GROUP

    /** True if the shell user may create trusted displays with system decorations (desktop mode). */
    fun canCreateDesktop(): Boolean = Build.VERSION.SDK_INT >= 34 &&
        context.packageManager.checkPermission("android.permission.ADD_TRUSTED_DISPLAY", SHELL_PACKAGE) ==
        android.content.pm.PackageManager.PERMISSION_GRANTED

    // MARK: Window manager

    /**
     * Whether the lock screen is showing, straight from the window manager's
     * binder (KeyguardManager can't be created in this process on Android 17:
     * "ApplicationSharedMemory not initialized").
     */
    fun isKeyguardLocked(): Boolean = try {
        val binder = Class.forName("android.os.ServiceManager").getDeclaredMethod("getService", String::class.java)
            .invoke(null, "window") as android.os.IBinder
        val wm = Class.forName("android.view.IWindowManager\$Stub").getMethod("asInterface", android.os.IBinder::class.java)
            .invoke(null, binder)
        wm.javaClass.getMethod("isKeyguardLocked").invoke(wm) as Boolean
    } catch (e: Throwable) {
        Log.w(TAG, "Couldn't ask whether the lock screen is showing: ${e.cause ?: e}")
        true
    }

    // MARK: Input

    private val inputManager: InputManager by lazy { context.getSystemService(InputManager::class.java) }
    private val injectMethod by lazy {
        InputManager::class.java.getMethod("injectInputEvent", InputEvent::class.java, Int::class.javaPrimitiveType)
    }
    private val setDisplayIdMethod by lazy { InputEvent::class.java.getMethod("setDisplayId", Int::class.javaPrimitiveType) }

    /** Injects [event] on [displayId] without waiting for it to be handled. */
    fun inject(event: InputEvent, displayId: Int): Boolean {
        return try {
            if (displayId != 0) setDisplayIdMethod.invoke(event, displayId)
            injectMethod.invoke(inputManager, event, 0) as Boolean
        } catch (e: Exception) {
            Log.w(TAG, "Couldn't inject $event: ${e.cause ?: e}")
            false
        }
    }
}
