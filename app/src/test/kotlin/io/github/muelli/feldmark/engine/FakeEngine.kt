// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark.engine

/** An engine without a process. The test decides when commands finish. */
class FakeEngine(private val pid: Int, private val address: String? = null, private val pending: Long = 0) : IEngine.Stub() {
    lateinit var ui: IEngineListener
    val calls = mutableListOf<String>()
    var lastId = pending

    override fun pid() = pid
    override fun address() = address
    override fun pending() = pending
    override fun addListener(listener: IEngineListener) { ui = listener }
    override fun connect(id: Long, address: String) { calls += "connect $address"; lastId = id }
    override fun execute(id: Long, command: String) { calls += command; lastId = id }
    override fun abort(id: Long) { calls += if (id == lastId) "abort" else "abort of another command" }
    override fun shutdown() { calls += "shutdown" }

    fun finish(code: Int = 0, connected: Boolean = true) = ui.onFinished(lastId, code, connected)
}

/** Hands out a new [FakeEngine] whenever the session starts one. */
class FakeHost(private val answers: Boolean = true) : EngineSession.Host {
    val session = EngineSession(this)
    val engines = mutableListOf<FakeEngine>()
    val killed = mutableListOf<Int>()
    val engine get() = engines.last()
    private var alive = false

    override fun start(): Boolean {
        if (answers && !alive) {
            alive = true
            engines += FakeEngine(pid = 100 + engines.size)
            session.attach(engine)
        }
        return answers
    }

    override fun kill(pid: Int) {
        killed += pid
        die()
    }

    fun die() {
        alive = false
        session.detach()
    }

    fun connected(address: String = "192.168.43.17"): FakeHost {
        session.connect(address)
        engine.finish()
        engine.finish()
        return this
    }
}
