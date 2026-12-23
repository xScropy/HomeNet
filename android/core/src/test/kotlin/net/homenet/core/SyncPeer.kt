package net.homenet.core

import java.net.Socket

/** args: pairing text. Adds one phone with 1 GB on "Home" and a SIM, syncs, and prints what it holds. */
fun main(args: Array<String>) {
    val c = Household.parse(args[0])!!
    val s = MemoryStore("testphone", "موبايل الاختبار")
    val now = System.currentTimeMillis() / 3_600_000
    s.add("wifi:Home", now, 1L shl 30, 5_000_000); s.add("sim:testphone:1", now, 300_000_000, 1_000_000, Kinds.MOBILE)
    s.addApp("wifi:Home", "android:com.example.video", System.currentTimeMillis() / 86_400_000, 900_000_000)
    val (ip, port) = c.hosts.first().split(':')
    val peer = Socket(ip, port.toInt()).use { SyncSession.connect(it.getInputStream(), it.getOutputStream(), s, c.household) }
    println("synced with $peer; devices=${s.devices().size} rows=${s.usage(0, Long.MAX_VALUE).size} peerBytes=${s.usage(0, Long.MAX_VALUE).filter { it.device == peer }.sumOf { it.rx + it.tx }}")
}
