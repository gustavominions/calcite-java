package calcite.runtime;

import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;

/** Explicit local, bounded actual MultiDimension PREGEN lifecycle. No
 * listener, client, plugin command, guest or remote capability. */
public final class ManagedLocalRuntime {
    private ManagedLocalRuntime(){}
    public static int cli(String[] args){
        try{
            List<String> queries=List.of();
            if(args.length>10&&args[args.length-1].startsWith("query=")){
                queries=List.of(args[args.length-1].substring(6).split(",",-1));
                if(queries.size()>6||queries.stream().distinct().count()!=queries.size()||
                        !Set.of("seed","difficulty","time","gametime","slime","state").containsAll(queries))throw new IOException("invalid private read-only queries");
                args=Arrays.copyOf(args,args.length-1);
            }
            Integer setTime=null;
            if(args.length>10&&args[args.length-1].startsWith("set-time=")){
                setTime=Integer.valueOf(args[args.length-1].substring(9));
                if(setTime<0)throw new IOException("private set-time must be nonnegative");
                args=Arrays.copyOf(args,args.length-1);
            }
            if(args.length<10||args.length>12){System.err.println("Usage: --run-managed-world WORLD OWNER:PATH TYPE GENERATOR SEED ASSETS X Z JOURNAL_DIR [RESIDENT_TICKS [ordinary=DX:DZ,...]] [set-time=TICKS] [query=seed,difficulty,time,gametime,slime,state]");return 2;}
            int residentTicks=args.length>=11?Integer.parseInt(args[10]):0;
            if(args.length>=11&&(residentTicks<1||residentTicks>100))throw new IOException("private resident ticks must be 1..100");
            String name=args[2];int colon=name.indexOf(':');if(colon<=0)throw new IOException("managed world requires namespace");
            var request=new CompoundTag(Map.of("dimension_type",new StringTag(args[3]),"generator",new StringTag(args[4]),"seed",new LongTag(Long.parseLong(args[5]))));
            Path assets=Path.of(args[6]),root=Path.of(args[1]),journal=Path.of(args[9]);var center=new ChunkPos(Integer.parseInt(args[7]),Integer.parseInt(args[8]));
            Set<ChunkPos> ordinary=null;
            if(args.length==12){
                if(!args[11].startsWith("ordinary="))throw new IOException("expected ordinary center offsets");
                ordinary=new LinkedHashSet<>();
                for(String offset:args[11].substring(9).split(",",-1)){
                    if(!offset.matches("-?[01]:-?[01]"))throw new IOException("ordinary offsets must be -1..1");
                    var axes=offset.split(":");
                    if(!ordinary.add(new ChunkPos(center.x()+Integer.parseInt(axes[0]),center.z()+Integer.parseInt(axes[1]))))
                        throw new IOException("duplicate ordinary center");
                }
            }
            try(var save=SavedWorldStart.open(root);
                var lease=save.openManagedRuntime(name.substring(0,colon),name,request,assets,center,journal,residentTicks>0,ordinary)){
                var generator=save.stockGeneration("minecraft:overworld",SurfaceAssets.open(assets.resolve("surface.json.gz")),
                        CarverAssets.open(assets.resolve("carvers.json.gz")),assets.resolve("features.gz"),null);
                var spec=new TicketedStockWorld.Spec(generator,SavedChunkTicks.stockOwner(),unused->TicketedStockWorld.MultiDimension.headlessHooks(),
                        2,2,1,1,()->false,time->{});
                try(var world=new TicketedStockWorld.MultiDimension(save,List.of(spec));
                    var managed=world.openManaged(lease)){
                    long deadline=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(ordinary!=null?240:residentTicks>0?120:lease.overworldPregen()?120:30);
                    while(!managed.ready()){
                        if(System.nanoTime()-deadline>=0)throw new IOException("private managed FULL demand timed out");
                        world.tick();Thread.sleep(2);
                    }
                    if(setTime!=null)managed.setLocalTime(setTime);
                    for(int i=0;i<residentTicks;i++)managed.residentTick();
                    System.out.println("Private managed FULL ready: "+name+" "+center+" seed "+managed.seed()+"; resident ticks "+residentTicks);
                    for(String wanted:queries){
                        if(wanted.equals("state")){System.out.println("Private managed state: "+managed.localState());continue;}
                        if(wanted.equals("slime")){System.out.println("Private managed slime chunk: "+managed.slimeChunk());continue;}
                        String command=switch(wanted){case "time"->"time query time";case "gametime"->"time query gametime";default->wanted;};
                        var reply=managed.query(command);
                        System.out.println("Private managed /"+command+" result="+reply.result()+" "+calcite.wire.PlayChatPresentation.decodeSystem(reply.packet()).content());
                    }
                }
            }
            return 0;
        }catch(InterruptedException stop){Thread.currentThread().interrupt();return 1;}
        catch(IOException|RuntimeException failure){System.err.println("Managed runtime refused: "+failure);return 1;}
    }
}
