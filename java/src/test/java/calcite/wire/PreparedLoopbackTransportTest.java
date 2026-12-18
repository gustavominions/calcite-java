package calcite.wire;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.Objects;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

public final class PreparedLoopbackTransportTest {
    private static final TcpFrameCodec FRAMES=TcpFrameCodec.uncompressed();
    private static final int TIMEOUT=3000;

    public static void main(String[] args)throws Exception {
        refuses(new Socket(),"live loopback connection");
        try(var listener=new ServerSocket()) {
            listener.bind(new InetSocketAddress(InetAddress.getLoopbackAddress(),0));
            listener.setSoTimeout(TIMEOUT);
            try(var client=connect(listener)) {
                refuses(listener.accept(),"read timeout");
                expect(-1,client.getInputStream().read());
            }
            try(var client=connect(listener);var accepted=listener.accept()) {
                accepted.setSoTimeout(TIMEOUT);
                var center=new PlayWorldPackets.ChunkCenter(0,0);
                try(var transport=PreparedLoopbackTransport.claim(accepted);
                        var workers=Executors.newVirtualThreadPerTaskExecutor()) {
                    expect(client.getLocalAddress(),transport.peer());
                    var waiting=new CountDownLatch(1);
                    var releaseWriter=new CountDownLatch(1);
                    var reader=workers.submit(()->{
                        var loaded=PlayMovementPackets.read(FRAMES.read(transport.input()));
                        expect(new PlayMovementPackets.PlayerLoaded(),loaded);
                        waiting.countDown();
                        return FRAMES.read(transport.input());
                    });
                    var writer=workers.submit(()->{
                        expect(true,releaseWriter.await(TIMEOUT,TimeUnit.MILLISECONDS));
                        FRAMES.write(transport.output(),PlayWorldPackets.writeChunkCenter(center));
                        transport.output().flush();
                        return null;
                    });
                    try {
                        FRAMES.write(client.getOutputStream(),PlayMovementPackets.write(new PlayMovementPackets.PlayerLoaded()));
                        expect(true,waiting.await(TIMEOUT,TimeUnit.MILLISECONDS));
                        try { reader.get(80,TimeUnit.MILLISECONDS);throw new AssertionError("reader returned before input stop"); }
                        catch(TimeoutException waitingForPacket) { /* wait for the next ordinary Play frame */ }
                        transport.stopReading();
                        expect(null,reader.get(TIMEOUT,TimeUnit.MILLISECONDS));
                        expect(true,accepted.isInputShutdown());
                        expect(false,accepted.isOutputShutdown());
                        expect(false,writer.isDone());
                    }finally{releaseWriter.countDown();}
                    writer.get(TIMEOUT,TimeUnit.MILLISECONDS);
                }
                expect(true,accepted.isClosed());
                expect(center,PlayWorldPackets.readChunkCenter(FRAMES.read(client.getInputStream())));
                expect(null,FRAMES.read(client.getInputStream()));
            }
        }
        System.out.println("Prepared loopback transport: input stop wakes reader and preserves final Play frame through close");
    }

    private static Socket connect(ServerSocket listener)throws IOException {
        var client=new Socket();
        try {
            client.connect(listener.getLocalSocketAddress(),TIMEOUT);
            client.setSoTimeout(TIMEOUT);
            return client;
        }catch(IOException failure){client.close();throw failure;}
    }

    private static void refuses(Socket socket,String reason)throws IOException {
        try(var ignored=PreparedLoopbackTransport.claim(socket)) { throw new AssertionError("unusable socket accepted"); }
        catch(IOException failure) {
            if(!failure.getMessage().contains(reason))throw failure;
        }
        expect(true,socket.isClosed());
    }

    private static void expect(Object expected,Object actual) {
        if(!Objects.equals(expected,actual))throw new AssertionError("expected "+expected+", got "+actual);
    }
}
