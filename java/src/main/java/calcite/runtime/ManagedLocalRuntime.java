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
                if(queries.size()>16||queries.stream().distinct().count()!=queries.size()||
                        queries.stream().anyMatch(q->!Set.of("seed","difficulty","time","gametime","slime","state","border","world-state").contains(q)&&
                                !(q.startsWith("rule:")&&q.length()>5&&q.length()<=133)))throw new IOException("invalid private read-only queries");
                args=Arrays.copyOf(args,args.length-1);
            }
            boolean farm=args.length>10&&args[args.length-1].equals("farm=true");
            if(farm)args=Arrays.copyOf(args,args.length-1);
            var changes=new LinkedHashMap<String,String>();
            while(args.length>10){
                String option=args[args.length-1];int sep=option.indexOf('=');
                if(sep<0||!Set.of("set-time","pvp","spawning","difficulty","clear-weather","rain-weather","border-size","border-center").contains(option.substring(0,sep)))break;
                if(changes.putIfAbsent(option.substring(0,sep),option.substring(sep+1))!=null)throw new IOException("duplicate local setting");
                args=Arrays.copyOf(args,args.length-1);
            }
            // Fully validate all input before taking a physical owner.
            var accepted=new LinkedHashMap<String,Object>();
            for(var change:changes.entrySet()){
                String key=change.getKey(),value=change.getValue();
                Object typed=switch(key){
                    case "set-time","clear-weather","rain-weather"->{int ticks=Integer.parseInt(value);if(ticks<0||!key.equals("set-time")&&ticks==0)throw new IOException("invalid local time");yield ticks;}
                    case "border-size","border-center"->{
                        var parts=value.split(":",-1);if(parts.length!=2)throw new IOException("invalid private border descriptor");
                        double first=Double.parseDouble(parts[0]),second=key.equals("border-size")?Integer.parseInt(parts[1]):Double.parseDouble(parts[1]);
                        if(!Double.isFinite(first)||!Double.isFinite(second)||key.equals("border-size")&&(first<1||first>PreparedWorldBorder.MAX_SIZE||second<0)||
                                key.equals("border-center")&&(Math.abs(first)>PreparedWorldBorder.MAX_CENTER||Math.abs(second)>PreparedWorldBorder.MAX_CENTER))
                            throw new IOException("invalid private border geometry");
                        yield new double[]{first,second};
                    }
                    case "difficulty"->calcite.wire.PlayJoinPackets.Difficulty.valueOf(value.toUpperCase(Locale.ROOT));
                    case "pvp"->{if(!Set.of("true","false").contains(value))throw new IOException("invalid local pvp");yield Boolean.valueOf(value);}
                    case "spawning"->{if(!value.equals("false"))throw new IOException("positive spawning has no adopted owner");yield false;}
                    default->throw new IOException("unknown local setting");
                };
                accepted.put(key,typed);
            }
            if(args.length<10||args.length>12){System.err.println("Usage: --run-managed-world WORLD OWNER:PATH TYPE GENERATOR SEED ASSETS X Z JOURNAL_DIR [farm=true | RESIDENT_TICKS [ordinary=DX:DZ,...]] [set-time=TICKS] [pvp=true|false] [difficulty=peaceful|easy|normal|hard] [spawning=false] [clear-weather=TICKS|rain-weather=TICKS] [border-size=DIAMETER:TICKS] [border-center=X:Z] [query=seed,difficulty,time,gametime,slime,state,border,world-state,rule:NAME]");return 2;}
            int residentTicks=args.length>=11?Integer.parseInt(args[10]):0;
            if(farm&&(args.length!=10||!accepted.isEmpty()))throw new IOException("initial farm is paused PREGEN only");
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
                var lease=farm?save.openManagedFarmRuntime(name.substring(0,colon),name,request,assets,center,journal):
                    save.openManagedRuntime(name.substring(0,colon),name,request,assets,center,journal,residentTicks>0,ordinary)){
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
                    for(var change:accepted.sequencedEntrySet().reversed())switch(change.getKey()){
                        case "set-time"->managed.setLocalTime((Integer)change.getValue());
                        case "pvp"->managed.setLocalPvp((Boolean)change.getValue());
                        case "difficulty"->managed.setLocalDifficulty((calcite.wire.PlayJoinPackets.Difficulty)change.getValue());
                        case "spawning"->managed.setLocalSpawning(false);
                        case "clear-weather"->managed.setLocalWeather(StockWeatherCommands.Kind.CLEAR,(Integer)change.getValue());
                        case "rain-weather"->managed.setLocalWeather(StockWeatherCommands.Kind.RAIN,(Integer)change.getValue());
                        case "border-size"->{var pair=(double[])change.getValue();managed.setLocalBorderSize(pair[0],(int)pair[1]);}
                        case "border-center"->{var pair=(double[])change.getValue();managed.setLocalBorderCenter(pair[0],pair[1]);}
                        default->throw new AssertionError();
                    }
                    for(int i=0;i<residentTicks;i++)managed.residentTick();
                    System.out.println("Private managed FULL ready: "+name+" "+center+" seed "+managed.seed()+"; resident ticks "+residentTicks);
                    for(String wanted:queries){
                        if(wanted.equals("state")){System.out.println("Private managed state: "+managed.localState());continue;}
                        if(wanted.equals("border")){System.out.println("Private managed border: "+managed.localBorder());continue;}
                        if(wanted.equals("world-state")){System.out.println("Private managed world state: "+managed.localWorldState());continue;}
                        if(wanted.startsWith("rule:")){System.out.println("Private managed "+wanted+" = "+managed.localGameRule(wanted.substring(5)).orElse("(not found)"));continue;}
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
