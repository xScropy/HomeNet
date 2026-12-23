package net.homenet

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import android.os.ParcelFileDescriptor
import androidx.annotation.Keep
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import net.homenet.core.NetstatsDump
import net.homenet.core.Dump
import rikka.shizuku.Shizuku
import kotlin.coroutines.resume

/** Runs in Shizuku's shell process, which may print the system's per-network record. It runs that one command only. */
@Keep class DumpService : IDumpService.Stub() {
    override fun destroy() = System.exit(0)
    override fun netstats(apps: Boolean): ParcelFileDescriptor {
        val (read, write) = ParcelFileDescriptor.createPipe()
        Thread {
            ParcelFileDescriptor.AutoCloseOutputStream(write).use { out ->
                runCatching { ProcessBuilder(listOfNotNull("dumpsys", "netstats", "--full", "--uid".takeIf { apps })).redirectErrorStream(true).start().inputStream.use { it.copyTo(out) } }
            }
        }.start()
        return read
    }
}

object ShizukuStats {
    enum class State { MISSING, STOPPED, NEEDS_PERMISSION, READY }
    const val PACKAGE = "moe.shizuku.privileged.api"

    fun state(ctx: Context): State = when {
        Shizuku.pingBinder() -> if (granted()) State.READY else State.NEEDS_PERMISSION
        runCatching { ctx.packageManager.getPackageInfo(PACKAGE, 0) }.isSuccess -> State.STOPPED
        else -> State.MISSING
    }
    private fun granted() = runCatching { !Shizuku.isPreV11() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED }.getOrDefault(false)
    fun ready() = Shizuku.pingBinder() && granted()
    fun request() = runCatching { Shizuku.requestPermission(1) }

    /** Empty when Shizuku goes away or the format is not one we know; the caller then uses the public API. */
    suspend fun read(ctx: Context, apps: Boolean): Dump {
        val args = Shizuku.UserServiceArgs(ComponentName(ctx.packageName, DumpService::class.java.name)).daemon(false).processNameSuffix("dump").version(2)
        var conn: ServiceConnection? = null
        return try {
            withTimeout(60_000) {
                val binder = suspendCancellableCoroutine<IBinder> { k ->
                    conn = object : ServiceConnection {
                        override fun onServiceConnected(n: ComponentName, b: IBinder) { if (k.isActive) k.resume(b) }
                        override fun onServiceDisconnected(n: ComponentName) { k.cancel() }
                    }.also { Shizuku.bindUserService(args, it) }
                }
                withContext(Dispatchers.IO) {
                    ParcelFileDescriptor.AutoCloseInputStream(IDumpService.Stub.asInterface(binder).netstats(apps)).bufferedReader().useLines { NetstatsDump.parse(it) }
                }
            }
        } catch (e: Exception) { if (!kotlin.coroutines.coroutineContext[kotlinx.coroutines.Job]!!.isActive) throw e; Dump(emptyList(), emptyList())
        } finally { conn?.let { runCatching { Shizuku.unbindUserService(args, it, true) } } }
    }
}
