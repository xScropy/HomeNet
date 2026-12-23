package net.homenet.core

import kotlinx.serialization.Serializable

object Kinds {
    const val WIFI = "wifi"; const val MOBILE = "mobile"; const val ETHERNET = "ethernet"; const val OTHER = "other"; const val VIRTUAL = "virtual"
}

@Serializable data class Device(val id: String, val name: String, val kind: String, val at: Long, val hidden: Boolean = false)
@Serializable data class Network(val key: String, val kind: String, val name: String, val at: Long)
@Serializable data class Pref(val key: String, val name: String? = null, val into: String? = null, val hotspot: String? = null, val at: Long)
data class UsageRow(val device: String, val network: String, val hour: Long, val rx: Long, val tx: Long, val rev: Long = 0)

@Serializable data class AppName(val app: String, val name: String, val at: Long)
/** [day] is an epoch day in the device's time zone. */
data class AppRow(val device: String, val network: String, val app: String, val day: Long, val rx: Long, val tx: Long, val rev: Long = 0)

data class Bytes(val rx: Long = 0, val tx: Long = 0) {
    val total get() = rx + tx
    operator fun plus(o: Bytes) = Bytes(rx + o.rx, tx + o.tx)
    operator fun minus(o: Bytes) = Bytes(maxOf(0, rx - o.rx), maxOf(0, tx - o.tx))
}

/** What syncing and reporting need from storage. */
interface Storage {
    val deviceId: String
    fun devices(): List<Device>
    fun networks(): List<Network>
    fun prefs(): List<Pref>
    fun usage(fromHour: Long, toHour: Long): List<UsageRow>
    fun usageAbove(device: String, rev: Long): List<UsageRow>
    fun have(): Map<String, Long>
    fun merge(devices: List<Device>, networks: List<Network>, prefs: List<Pref>, usage: Sequence<UsageRow>): Int
    fun appNames(): List<AppName>
    /** Without this device's own apps when its owner does not share them. */
    fun sharedAppNames(): List<AppName>
    fun apps(fromDay: Long, toDay: Long): List<AppRow>
    fun appsAbove(device: String, rev: Long): List<AppRow>
    /** Leaves this device out when its owner does not share its apps. */
    fun haveApps(): Map<String, Long>
    fun mergeApps(names: List<AppName>, rows: Sequence<AppRow>): Int
}
