package calcite.world;

import calcite.wire.NbtCodec.StringTag;
import java.lang.management.ManagementFactory;
import java.util.Arrays;
import java.util.Locale;
import java.util.Objects;
import java.util.Random;
import java.util.zip.GZIPInputStream;

public final class CellGroupsBench {
    private static final ChunkProperties P=ChunkProperties.vanilla26_4_1();
    private static volatile long sink;
    public static void main(String[] args)throws Exception{
        boolean indexed=args.length>0&&args[0].equals("indexed");
        byte[] conductors;
        try(var in=new GZIPInputStream(Objects.requireNonNull(CellGroupsBench.class.getResourceAsStream("resident-conductors-26.4.1.bin.gz")))){
            conductors=in.readAllBytes();
        }
        var random=new Random(1590);
        var chunks=new WorldChunk[128];
        int stone=state("stone"),wheat=state("wheat"),chest=state("chest");
        for(int i=0;i<chunks.length;i++){
            var chunk=new WorldChunk(-64,8,P);
            for(int s=0;s<chunk.sectionCount();s++){
                var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,P.stateCount(),(s&1)==0?stone:0);
                for(int cell=0;cell<4;cell++)palette.set(random.nextInt(4096),wheat);
                palette.set(random.nextInt(4096),chest);
                chunk.restoreSection(-64+16*s,palette,null);
            }
            chunks[i]=chunk;
        }
        var mx=ManagementFactory.getThreadMXBean();
        long cold=mx.getCurrentThreadCpuTime();
        if(indexed)for(var chunk:chunks)for(int s=0;s<chunk.sectionCount();s++)chunk.randomTickMask(s);
        double coldMs=(mx.getCurrentThreadCpuTime()-cold)/1e6;
        double[] ticks=new double[7],origins=new double[7];
        long tickChecksum=0,originChecksum=0;
        for(int round=-4;round<ticks.length;round++){
            int seed=1590;
            long selected=0,tickCount=0;
            long at=mx.getCurrentThreadCpuTime();
            for(int iter=0;iter<600;iter++)for(int c=0;c<chunks.length;c++){
                var world=chunks[c];
                for(int s=0;s<world.sectionCount();s++){
                    var counts=world.counts(s);
                    if(counts.ticking()==0&&counts.tickingFluid()==0)continue;
                    long mask=indexed?world.randomTickMask(s):~0L;
                    int baseY=world.minY()+s*16;
                    for(int roll=0;roll<3;roll++){
                        seed=seed*3+1013904223;
                        int bits=seed>>2,x=bits&15,localY=(bits>>16)&15,z=(bits>>8)&15;
                        if(indexed&&(mask&(1L<<((localY<<2)|(z>>2))))==0)continue;
                        int state=world.block(x,baseY+localY,z);
                        if(P.ticking(state)||P.tickingFluid(state)){
                            selected=selected*31+(c<<24)+(s<<16)+(localY<<8)+(z<<4)+x;
                            tickCount++;
                            if(indexed)mask=world.randomTickMask(s);
                        }
                    }
                }
            }
            long checksum=selected^seed^tickCount;
            double elapsed=(mx.getCurrentThreadCpuTime()-at)/1e6;
            if(round>=0){ticks[round]=elapsed;tickChecksum=checksum;}
            sink=checksum;

            long origin=0;seed=91590;
            at=mx.getCurrentThreadCpuTime();
            for(int i=0;i<2000000;i++){
                seed=seed*3+1013904223;
                int bits=seed>>2;
                var world=chunks[(bits>>>4)&127];
                int x=bits&15,z=(bits>>>8)&15,y=(bits>>>16)&127;
                y-=64;
                int known=indexed?world.knownConductor(x,y,z):-1;
                if(known<0){
                    int state=world.block(x,y,z);
                    known=(conductors[state>>>3]&(1<<(state&7)))!=0?1:0;
                }
                origin+=known;
            }
            elapsed=(mx.getCurrentThreadCpuTime()-at)/1e6;
            if(round>=0){origins[round]=elapsed;originChecksum=origin;}
            sink=origin;
        }
        Arrays.sort(ticks);Arrays.sort(origins);
        System.out.printf(Locale.ROOT,"cold_ms %.3f random_ms %.3f spawn_ms %.3f checksum %016x/%d%n",coldMs,ticks[3],origins[3],tickChecksum,originChecksum);
    }
    private static int state(String name){return VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag("minecraft:"+name));}
}
