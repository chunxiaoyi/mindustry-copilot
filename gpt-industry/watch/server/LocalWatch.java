package mindustry.net;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.channels.ClosedSelectorException;

/** v160.9 transport for local observation. Never fall back to the wildcard address. */
public final class LocalWatch extends ArcNetProvider {
    @Override public void hostServer(int port) throws IOException {
        connections.clear();
        // The v160.9 default adds wildcard UDP 20151 even when both game sockets use loopback.
        // Fail closed if the Arc discovery control changes.
        try {
            var group=arc.net.Server.class.getDeclaredField("multicastGroup");
            group.setAccessible(true);
            group.set(server, null);
        } catch(ReflectiveOperationException failure) {
            throw new IOException("Cannot disable LAN discovery",failure);
        }
        var address = new InetSocketAddress("127.0.0.1", port);
        server.bind(address, address);
        serverThread = new Thread(() -> {
            try { server.run(); }
            catch (ClosedSelectorException closed) { /* local host stopped */ }
            catch (Throwable failure) { arc.util.Threads.throwAppException(failure); }
        }, "Local watch");
        serverThread.setDaemon(true);
        serverThread.start();
    }
}
