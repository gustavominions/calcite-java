package calcite.wire;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

public final class ConfigurationInboxTest {
    private static ConfigurationPackets.CustomPayload payload(byte value){return new ConfigurationPackets.CustomPayload("a:b",new byte[]{value});}
    public static void main(String[] args)throws Exception{
        try(var executor=Executors.newVirtualThreadPerTaskExecutor();var inbox=new ConfigurationInbox()){
            var entered=new CountDownLatch(1);var release=new CountDownLatch(1);var sent=new CountDownLatch(2);
            var outputs=new ArrayList<Byte>();var reads=new AtomicInteger();
            var waiting=executor.submit(()->inbox.receive(()->{
                reads.incrementAndGet();entered.countDown();
                try{if(!release.await(2,TimeUnit.SECONDS))throw new IOException("timed out waiting for client");}
                catch(InterruptedException e){throw new IOException(e);}
                return new byte[]{7};
            },p->{outputs.add(p.bytes()[0]);sent.countDown();}));
            if(!entered.await(2,TimeUnit.SECONDS))throw new AssertionError("no inbound read");
            inbox.offer(payload((byte)1));inbox.offer(payload((byte)2));
            if(!sent.await(2,TimeUnit.SECONDS))throw new AssertionError("posts stalled behind blocked input");
            release.countDown();
            if(waiting.get(2,TimeUnit.SECONDS)[0]!=7||reads.get()!=1||!outputs.equals(List.of((byte)1,(byte)2)))
                throw new AssertionError("FIFO or read-ahead");
        }
        try(var inbox=new ConfigurationInbox()){
            for(int i=0;i<129;i++)inbox.offer(payload((byte)i));
            try{inbox.receive(()->new byte[0],p->{throw new AssertionError("saturated sink emitted");});throw new AssertionError("unbounded inbox");}
            catch(ProtocolException expected){if(!expected.getMessage().contains("limit"))throw expected;}
        }
        System.out.println("configuration inbox: FIFO posts during blocked input, no read ahead, bounded egress");
    }
}
