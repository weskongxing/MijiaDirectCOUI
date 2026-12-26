package com.mijiadirect.coui.xposed.mydevices

import android.content.Context
import android.graphics.drawable.Drawable
import android.util.AttributeSet
import android.view.Gravity
import android.view.View
import android.widget.*

/** ColorOS 17 host objects must use the Device Space class loader and theme. */
internal object HostSheetUi {
    private fun widget(ctx: Context, path: String) =
        ctx.classLoader.loadClass("com.coui.appcompat.$path")
            .getConstructor(Context::class.java, AttributeSet::class.java).newInstance(ctx, null)

    // Inflate the host's panel style so COUI owns touch motion, shadows and hit targets.
    fun toolbar(ctx: Context, labels: List<String>, close: () -> Unit, choose: (Int) -> Unit): View? =
        runCatching {
            fun id(type: String, name: String) = ctx.resources.getIdentifier(name, type, ctx.packageName)
            val root = android.view.LayoutInflater.from(ctx)
                .inflate(id("layout", "coui_panel_layout"), null) as LinearLayout
            val bar = root.findViewById<android.view.ViewGroup>(id("id", "bottom_sheet_toolbar"))
            root.removeView(bar)
            bar.visibility = View.VISIBLE
            val cls = bar.javaClass
            cls.getMethod("setIsTitleCenterStyle", Boolean::class.javaPrimitiveType).invoke(bar, true)
            cls.getMethod("inflateMenu", Int::class.javaPrimitiveType).invoke(bar, id("menu", "plugin_panel_toolbar"))
            val menu = cls.getMethod("getMenu").invoke(bar) as android.view.Menu
            val exit = checkNotNull(menu.findItem(id("id", "plugin_panel_toolbar_close")))
            menu.removeItem(id("id", "plugin_panel_toolbar_remove"))
            check(menu.size() == 1)
            exit.setOnMenuItemClickListener { close(); true }
            labels.forEachIndexed { i, label ->
                menu.add(0, 0x3100 + i, i + 1, label).apply {
                    setShowAsAction(android.view.MenuItem.SHOW_AS_ACTION_NEVER)
                    setOnMenuItemClickListener { choose(i); true }
                }
            }
            cls.getMethod("setIfInBlurWindow", Boolean::class.javaPrimitiveType).invoke(bar, true)
            // Device Space enables popup material independently from the toolbar.
            runCatching {
                val menuView = cls.getMethod("getMenuView").invoke(bar)
                val setter = menuView.javaClass.methods.first { it.name == "setOverflowMenuListener" }
                val listener = setter.parameterTypes.single()
                setter.invoke(menuView, java.lang.reflect.Proxy.newProxyInstance(ctx.classLoader, arrayOf(listener)) { proxy, method, args ->
                    when (method.name) {
                        "hashCode" -> System.identityHashCode(proxy)
                        "equals" -> proxy === args?.firstOrNull()
                        "toString" -> "PanelOverflowListener"
                        else -> {
                            if (method.name == "onOverflowMenuPreShow") runCatching {
                                val popup = args!!.first()
                                popup.javaClass.getMethod("g1", Boolean::class.javaPrimitiveType).invoke(popup, true)
                            }
                            null
                        }
                    }
                })
            }
            bar
        }.getOrNull()

    fun toggle(ctx: Context, checked: Boolean): CompoundButton? = runCatching {
        (widget(ctx, "couiswitch.COUISwitch") as CompoundButton).apply {
            isChecked = checked
            isClickable = false
            isFocusable = false
        }
    }.getOrNull()

    fun menu(anchor: View, labels: List<String>, choose: (Int) -> Unit) {
        val ctx = anchor.context
        // Same popup and item signatures as Device Space HomeCardView. Fall back on other builds.
        runCatching {
            val cls = ctx.classLoader.loadClass("com.coui.appcompat.poplist.b")
            val item = ctx.classLoader.loadClass("aa.oY").getConstructor(
                Drawable::class.java, String::class.java, Boolean::class.javaPrimitiveType)
            val popup = cls.getConstructor(Context::class.java).newInstance(ctx) as PopupWindow
            cls.getMethod("R0", View::class.java).invoke(popup, anchor)
            cls.getMethod("g1", Boolean::class.javaPrimitiveType).invoke(popup, true)
            cls.getMethod("W0", List::class.java).invoke(popup, labels.map { item.newInstance(null, it, true) })
            cls.getMethod("c1", AdapterView.OnItemClickListener::class.java).invoke(popup,
                AdapterView.OnItemClickListener { _, _, index, _ ->
                    popup.dismiss()
                    if (index in labels.indices) choose(index)
                })
            cls.getMethod("i1").invoke(popup)
            check(popup.isShowing)
        }.onFailure {
            Toast.makeText(ctx, "当前设备空间版本无法加载 COUI 菜单", Toast.LENGTH_SHORT).show()
        }
    }
}
