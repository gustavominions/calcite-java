package calcite.runtime;
import calcite.game.Vec3;
import calcite.wire.PlayWaypointPackets.Icon;
import calcite.world.ChunkPos;
import java.util.*;
import java.security.MessageDigest;

public class LocatorBench {
    static class P {
        StockLocator.Beacon b;
        P(StockLocator.Beacon b){this.b=b;}
    }
    static StockLocator.Beacon b(int i,double x,double z){
        return new StockLocator.Beacon(i,new UUID(9,i),"minecraft:overworld",new Vec3(x,64,z),
                ChunkPos.containing(x,z),10,false,true,60000000,60000000,Icon.DEFAULT);
    }
    static void run(int n,int ticks,boolean print)throws Exception {
        var sha=MessageDigest.getInstance("SHA-256");
        var peers=new ArrayList<P>();
        for(int i=0;i<n;i++)peers.add(new P(b(i,(i%16)*128,(i/16)*128)));
        var count=new long[]{0};
        var v=new StockLocator.Peer<P>(){
            public int entity(P p){return p.b.entity();}
            public boolean placed(P p){return true;}
            public StockLocator.Beacon beacon(P p){return p.b;}
            public boolean send(P p,List<byte[]> packets){
                for(byte[] packet:packets){sha.update((byte)p.b.entity());sha.update(packet);count[0]++;}
                return true;
            }
        };
        var locator=new StockLocator();
        locator.update(peers,v,true);
        long started=System.nanoTime();
        var t=(com.sun.management.ThreadMXBean)java.lang.management.ManagementFactory.getThreadMXBean();
        long before=t.getThreadAllocatedBytes(Thread.currentThread().threadId());
        for(int i=0;i<ticks;i++){
            int k=i%n;
            peers.get(k).b=b(k,(k%16)*128+1+i/n,(k/16)*128);
            locator.update(peers,v,true);
        }
        long bytes=t.getThreadAllocatedBytes(Thread.currentThread().threadId())-before;
        if(print)System.out.printf(Locale.ROOT,"%.3f ms, %.0f B/tick, %d packets, %s%n",(System.nanoTime()-started)/1e6,
                bytes/(double)ticks,count[0],HexFormat.of().formatHex(sha.digest()));
    }
    public static void main(String[] args)throws Exception {
        run(128,600,false);run(128,1200,true);
    }
}
