package calcite.wire;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.Socket;
import java.util.Objects;

/** Owns both sides of one accepted local connection, including teardown on refusal. */
final class PreparedLoopbackTransport implements AutoCloseable,LoginConfigurationSession.StopPlayRead {
    private final Socket socket;
    private final InputStream input;
    private final OutputStream output;

    private PreparedLoopbackTransport(Socket socket) throws IOException {
        this.socket=socket;
        input=socket.getInputStream();
        output=socket.getOutputStream();
    }

    static PreparedLoopbackTransport claim(Socket socket)throws IOException {
        return claim(socket,true);
    }

    static PreparedLoopbackTransport claim(Socket socket,boolean loopbackOnly)throws IOException {
        Objects.requireNonNull(socket);
        try {
            if(!socket.isConnected()||socket.isClosed()||socket.isInputShutdown()||socket.isOutputShutdown()||
                    loopbackOnly&&(!socket.getLocalAddress().isLoopbackAddress()||!socket.getInetAddress().isLoopbackAddress()))
                throw new IOException("prepared transport requires a live connection in the selected scope");
            if(socket.getSoTimeout()<=0)throw new IOException("prepared transport requires a read timeout");
            return new PreparedLoopbackTransport(socket);
        }catch(IOException|RuntimeException failure) {
            try { socket.close(); }
            catch(IOException close) { failure.addSuppressed(close); }
            throw failure;
        }
    }

    InetAddress peer(){return socket.getInetAddress();}
    InputStream input(){return input;}
    OutputStream output(){return output;}
    @Override public void stopReading()throws IOException { socket.shutdownInput(); }
    @Override public void beginPlay()throws IOException { socket.setSoTimeout(0); }
    @Override public void close()throws IOException { socket.close(); }
}
