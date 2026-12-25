package com.jarves.mh.outlaw.tool.net

import java.net.InetAddress
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Test connector: records every address the code asked to connect to, then actually connects to the loopback test
 * server on the same port. Tests feed the guard a fake PUBLIC resolution and assert the connect target was exactly that
 * vetted address; the guard itself is unchanged and still runs on every hop.
 */
class RecordingLoopbackConnector : PinnedConnector {
    val targets = CopyOnWriteArrayList<InetAddress>()
    override fun connect(address: InetAddress, port: Int, timeoutMs: Int): Socket {
        targets += address
        return Socket(InetAddress.getLoopbackAddress(), port)
    }
}
