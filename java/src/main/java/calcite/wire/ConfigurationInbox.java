package calcite.wire;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.util.ArrayDeque;

/** Wake the sole configuration writer for posts without consuming a following phase's bytes. */
final class ConfigurationInbox implements AutoCloseable {
    @FunctionalInterface interface Read { byte[] receive()throws IOException; }
    @FunctionalInterface interface Write { void send(ConfigurationPackets.CustomPayload payload)throws IOException; }
    private record Frame(byte[] body,IOException error){}
    private final ArrayDeque<Object> events=new ArrayDeque<>();
    private Thread reader;
    private int bytes,posts;
    private IOException error;
    private boolean closed;

    synchronized void offer(ConfigurationPackets.CustomPayload payload){
        if(closed||error!=null)return;
        int cost=payload.channel().length()+payload.size()+16;
        if(posts==128||cost>(32<<20)-bytes)error=new ProtocolException("configuration payload egress limit exceeded");
        else{events.addLast(payload);bytes+=cost;posts++;}
        notifyAll();
    }

    byte[] receive(Read read,Write write)throws IOException{
        synchronized(this){
            if(closed||reader!=null)throw new IllegalStateException("inactive configuration receiver");
            // Read exactly one frame. Even a pipelined first Play packet remains in the socket.
            reader=Thread.ofVirtual().name("calcite-config-input").start(()->{
                Frame frame;
                try{frame=new Frame(read.receive(),null);}
                catch(IOException failed){frame=new Frame(null,failed);}
                catch(RuntimeException failed){frame=new Frame(null,new IOException("configuration read failed",failed));}
                synchronized(this){
                    if(!closed){events.addLast(frame);notifyAll();}
                }
            });
        }
        while(true){
            ConfigurationPackets.CustomPayload payload;
            synchronized(this){
                while(events.isEmpty()&&error==null&&!closed){
                    try{wait();}catch(InterruptedException stop){
                        Thread.currentThread().interrupt();throw new InterruptedIOException("configuration writer interrupted");
                    }
                }
                if(error!=null)throw error;
                if(closed)throw new IOException("configuration ended");
                Object event=events.removeFirst();
                if(event instanceof Frame frame){
                    reader=null;if(frame.error()!=null)throw frame.error();return frame.body();
                }
                payload=(ConfigurationPackets.CustomPayload)event;
                bytes-=payload.channel().length()+payload.size()+16;posts--;
            }
            write.send(payload);
        }
    }

    @Override public synchronized void close(){
        closed=true;events.clear();bytes=posts=0;
        if(reader!=null)reader.interrupt();
        notifyAll();
    }
}
