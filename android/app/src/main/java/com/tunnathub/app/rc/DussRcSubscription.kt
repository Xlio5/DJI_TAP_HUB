package com.tunnathub.app.rc

import android.os.Binder
import android.os.IBinder
import android.os.Parcel
import android.os.Parcelable
import com.tunnathub.app.util.AppLog
import java.lang.reflect.Proxy

/** Uses the controller's installed protocol framework; no shell, root or TCP bridge. */
class DussRcSubscription(private val onSample: (RcInputSample) -> Unit) : AutoCloseable {
    private external fun enableProtocolAccess()
    private fun method(type: Class<*>, name: String, vararg parameters: Class<*>): java.lang.reflect.Method =
        Class::class.java.getDeclaredMethod("getDeclaredMethod", String::class.java,
            emptyArray<Class<*>>().javaClass).invoke(type, name, parameters) as java.lang.reflect.Method
    private fun field(type: Class<*>, name: String): java.lang.reflect.Field =
        Class::class.java.getDeclaredMethod("getDeclaredField", String::class.java)
            .invoke(type, name) as java.lang.reflect.Field
    private var manager: Any? = null
    private var listener: Any? = null
    private val descriptor = "com.dji.protocol.IPackListener"

    fun start() {
        try {
            System.loadLibrary("duss_access")
            enableProtocolAccess()
            // Match the vendor application's reflective access, restricted to DJI protocol classes.
            runCatching {
                val vm = Class.forName("dalvik.system.VMRuntime")
                val lookup = Class::class.java.getDeclaredMethod("getDeclaredMethod",
                    String::class.java, emptyArray<Class<*>>().javaClass)
                val get = lookup.invoke(vm, "getRuntime", emptyArray<Class<*>>()) as java.lang.reflect.Method
                val exempt = lookup.invoke(vm, "setHiddenApiExemptions", arrayOf(Array<String>::class.java)) as java.lang.reflect.Method
                exempt.invoke(get.invoke(null), arrayOf("Lcom/dji/protocol/"))
            }
            val managerClass = Class.forName("com.dji.protocol.ProtocolManager")
            val listenerClass = Class.forName(descriptor)
            val packClass = Class.forName("com.dji.protocol.Pack")
            val creator = field(packClass, "CREATOR").get(null) as Parcelable.Creator<*>
            val payload = field(packClass, "data")
            var received = 0L
            fun accept(pack: Any?) {
                if (pack == null) return
                val bytes = payload.get(pack) as? ByteArray ?: return
                val sample = DussRcReport.parse(bytes, System.currentTimeMillis()) ?: return
                onSample(sample)
                received++
                if (received == 1L || received % 500L == 0L)
                    AppLog.i("DussRc", "06AE received=$received bytes=${bytes.size}")
            }
            val binder = object : Binder() {
                override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
                    if (code == IBinder.INTERFACE_TRANSACTION) { reply?.writeString(descriptor); return true }
                    if (code !in 1..2) return super.onTransact(code, data, reply, flags)
                    data.enforceInterface(descriptor)
                    if (code == 1) runCatching {
                        if (data.readInt() != 0) accept(creator.createFromParcel(data))
                    }.onFailure { AppLog.w("DussRc", "callback: $it") }
                    else AppLog.w("DussRc", "Protocol listener reported failure")
                    if (flags and IBinder.FLAG_ONEWAY == 0) reply?.writeNoException()
                    return true
                }
            }
            val proxy = Proxy.newProxyInstance(listenerClass.classLoader, arrayOf(listenerClass)) { proxy, method, args ->
                when (method.name) {
                    "asBinder" -> binder
                    "onSuccess" -> { accept(args?.getOrNull(0)); null }
                    "onFailure" -> { AppLog.w("DussRc", "Protocol failure"); null }
                    "hashCode" -> System.identityHashCode(proxy)
                    "equals" -> proxy === args?.getOrNull(0)
                    "toString" -> "DussRcListener"
                    else -> null
                }
            }
            val filterClass = Class.forName("com.dji.protocol.PackFilter")
            val ruleClass = Class.forName("com.dji.protocol.PackRule")
            val builderClass = Class.forName("com.dji.protocol.PackRule\$Builder")
            val builder = builderClass.getConstructor().newInstance()
            method(builderClass, "cmd", Integer.TYPE, Integer.TYPE).invoke(builder, 6, 174)
            val rule = method(builderClass, "build").invoke(builder)
            val filter = method(filterClass, "obtain").invoke(null)
            method(filterClass, "addRule", ruleClass).invoke(filter, rule)
            val instance = method(managerClass, "getDefault").invoke(null)
            manager = instance
            listener = proxy
            method(managerClass, "addPackListener", filterClass, listenerClass).invoke(instance, filter, proxy)
            AppLog.i("DussRc", "Subscribed to 06AE; waiting for first packet")
        } catch (e: Throwable) {
            AppLog.w("DussRc", "Subscription unavailable: ${e.cause ?: e}")
            close()
        }
    }

    override fun close() {
        val instance = manager
        val callback = listener
        manager = null
        listener = null
        if (instance != null && callback != null) runCatching {
            method(instance.javaClass, "removePackListener", Class.forName(descriptor)).invoke(instance, callback)
        }.onFailure { AppLog.w("DussRc", "Unsubscribe: $it") }
    }
}
