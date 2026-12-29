package calcite.world;

import calcite.command.StockPlayerSelectors;
import calcite.game.AuthoritativeMovement;
import calcite.game.Vec3;
import calcite.runtime.PreparedCohortService;
import calcite.runtime.PreparedCohortService.Player;
import calcite.runtime.StockScoreboardCommands;
import calcite.wire.NbtCodec.*;
import calcite.wire.PlayChatPresentation;
import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;

public final class StockSelectorDistancePrefixTest {
    private static final String OVERWORLD="minecraft:overworld",NETHER="minecraft:the_nether";
    private static final int COUNT=512;
    private static final PreparedCohortService.CommandAccess ACCESS=(ids,stack,count)->{throw new AssertionError("unowned give");};
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    private static Player player(int i,int n,String dim,double x,double y,double z){
        var pos=new Vec3(x,y,z);var zero=new Vec3(0,0,0);
        var physics=new AuthoritativeMovement.Physics(pos,zero,true,false,false,false,null,false);
        var motion=new AuthoritativeMovement.Snapshot(physics,new AuthoritativeMovement.Angles(0,0),
                AuthoritativeMovement.Profile.SURVIVAL,pos,pos,zero,0,0,0,false,0,true,false);
        return new Player(new UUID(0,i+1),"P"+i,i+1,dim,motion,0,-1,0,-1,20).withSelectorOrder(i+1,n-i);
    }
    private static final Player ORIGIN=player(3000,3001,OVERWORLD,0,64,0);
    private static List<Player> roster(int n,int pattern){
        var out=new ArrayList<Player>(n);
        for(int i=0;i<n;i++){
            double x=i*7919%257-128,y=i*5%9+60,z=i*31%131-65;
            if(pattern==1&&(i%67==9||i%67==10))x=Double.longBitsToDouble(0x7ff8000000000001L);
            if(pattern==2&&(i==0||i%23==5))z=Double.longBitsToDouble(0xfff8000000000002L);
            if(pattern==3){
                if(i%17==0)x=Double.POSITIVE_INFINITY;
                if(i%17==1)x=Double.NEGATIVE_INFINITY;
                if(i%17==2)x=Double.MAX_VALUE;
                if(i%17==3)x=-0.0;
            }
            if(pattern==4){x=i%2==0?3.0:-3.0;y=64;z=0;}
            out.add(player(i,n,i%5==0?NETHER:OVERWORLD,x,y,z));
        }
        Collections.shuffle(out,new Random(3397));
        return List.copyOf(out);
    }
    private static String hash(List<Player> selected)throws Exception{
        return hashNames(selected.stream().map(Player::name).toList());
    }
    private static String hashNames(List<String> selected)throws Exception{
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(String.join(",",selected).getBytes(StandardCharsets.UTF_8)));
    }
    private record Row(int pattern,boolean filtered,String selector,int count,String digest){}
    private static List<Row> rows()throws Exception{
        var result=new ArrayList<Row>();
        try(var in=Objects.requireNonNull(StockSelectorDistancePrefixTest.class.getResourceAsStream("stock-selector-distance-prefix-native.tsv"))){
            for(String line:new String(in.readAllBytes(),StandardCharsets.UTF_8).split("\n")){
                var f=line.split("\t");result.add(new Row(Integer.parseInt(f[0]),f[1].equals("1"),f[2],Integer.parseInt(f[3]),f[4]));
            }
        }
        return List.copyOf(result);
    }
    private static void direct()throws Exception{
        var rosters=new ArrayList<List<Player>>();
        var cuts=new ArrayList<StockPlayerSelectors.Cut>();
        for(int pattern=0;pattern<5;pattern++){
            var roster=roster(COUNT,pattern);rosters.add(roster);cuts.add(new StockPlayerSelectors.Cut(roster));
        }
        int n=0,selectedCount=0;
        for(var row:rows()){
            var cut=cuts.get(row.pattern);var roster=rosters.get(row.pattern);
            StockPlayerSelectors.validate(row.selector);
            List<Player> picked;
            if(row.filtered){
                int[] calls={0};
                picked=cut.selectWhere(row.selector,ORIGIN,ORIGIN,p->{calls[0]++;return (p.entity()-1)%3!=0;});
                // Sorted limits must still visit all filters, even after a NaN
                // barrier has already filled the answer prefix.
                eq(calls[0],row.selector.contains("x=0")?COUNT-(COUNT+4)/5:COUNT);
            }else{
                picked=cut.select(row.selector,ORIGIN,ORIGIN);
                eq(picked,StockPlayerSelectors.select(row.selector,ORIGIN,roster,ORIGIN));
            }
            check(picked.size()==row.count&&hash(picked).equals(row.digest),row+" actual "+picked.stream().map(Player::name).toList());
            n++;selectedCount+=picked.size();
        }
        eq(n,400);
        System.out.println(n+" native stable distance prefixes; "+selectedCount+" exact ordered player rows, all sorted filters visited");
    }
    private static String feedback(StockScoreboardCommands board,String command,List<Player> players)throws Exception{
        var out=board.execute(command,4,true,ORIGIN,players,ACCESS).orElseThrow();
        var tag=(CompoundTag)PlayChatPresentation.decodeSystem(out.getFirst()).content();
        if(tag.children().get("extra") instanceof ListTag l)tag=(CompoundTag)l.elements().getFirst();
        return ((StringTag)tag.children().get("translate")).value();
    }
    private static List<String> scoreRows(Path file,String objective)throws Exception{
        var root=(CompoundTag)WorldTimeFiles.document(WorldTimeFiles.Image.capture(file)).tag();
        var data=(CompoundTag)root.children().get("data");
        var rows=(ListTag)data.children().get("PlayerScores");var result=new ArrayList<String>();
        for(var raw:rows.elements()){
            var f=((CompoundTag)raw).children();
            if(!new StringTag(objective).equals(f.get("Objective")))continue;
            eq(f.get("Score"),new IntTag(7));
            result.add(((StringTag)f.get("Name")).value());
        }
        return result;
    }
    private static void owner()throws Exception{
        var players=roster(COUNT,0);
        var wanted=List.of("@a[sort=nearest,limit=7]","@a[x=0,sort=furthest,limit=64]","@a[sort=furthest,limit=2]");
        var rows=rows().stream().filter(r->r.pattern==0&&!r.filtered&&wanted.contains(r.selector)).toList();
        eq(rows.size(),3);
        Path tmp=Files.createTempDirectory("selector-prefix-owner");
        try{
            Path world=Files.createDirectory(tmp.resolve("world")),rescue=Files.createDirectory(tmp.resolve("rescue"));
            SavedWorldStartTest.setUp(world);
            Path file=world.resolve("data/minecraft/scoreboard.dat");
            try(var save=SavedWorldStart.openWithRescueJournal(world,rescue,"world",8L<<20)){
                var board=StockScoreboardCommands.open(save);
                for(int i=0;i<rows.size();i++){
                    var row=rows.get(i);String objective="prefix"+i;
                    save.rescueTick(2L*i+1);
                    eq(feedback(board,"scoreboard objectives add "+objective+" dummy",players),"commands.scoreboard.objectives.add.success");
                    save.rescueTick(2L*i+2);
                    check(feedback(board,"scoreboard players set "+row.selector+" "+objective+" 7",players).startsWith("commands.scoreboard.players.set.success."),"native bounded command refused");
                    var actual=scoreRows(file,objective);
                    eq(actual.size(),row.count);eq(hashNames(actual),row.digest);
                    var frames=RescueJournalFrames.read(Files.readAllBytes(rescue.resolve("journal-1.bin")));
                    eq(frames.problem(),null);eq(frames.torn(),0);eq(frames.batches().size(),2*i+2);
                    check(Arrays.equals(frames.batches().getLast().records().getFirst().payload(),Files.readAllBytes(file)),"durable image mismatch");
                }
                byte[] before=Files.readAllBytes(file);
                check(board.execute("scoreboard players set "+rows.getFirst().selector+" prefix0 99",1,true,ORIGIN,players,ACCESS).isEmpty(),"permission changed");
                check(Arrays.equals(before,Files.readAllBytes(file)),"refusal wrote file");
            }
            try(var reopened=SavedWorldStart.openWithRescueJournal(world,rescue,"world",8L<<20)){
                for(int i=0;i<rows.size();i++)eq(hashNames(scoreRows(file,"prefix"+i)),rows.get(i).digest);
            }
            System.out.println("3 actual bounded native scoreboard commands and 6 durable journal batches, exact cold target order");
        }finally{try(var paths=Files.walk(tmp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
    private static final String[] QUERIES={
            "@a[sort=nearest,limit=2]","@a[sort=nearest,limit=7]","@a[sort=furthest,limit=17]",
            "@a[x=0,sort=furthest,limit=32]","@a[sort=nearest,limit=64]"};
    private static long run(StockPlayerSelectors.Cut cut,List<Player> players,int count,int offset){
        long digest=0;
        for(int n=0;n<count;n++){
            var source=players.get((n*17+offset)%players.size());
            var got=cut.select(QUERIES[n%QUERIES.length],source,source);
            digest=digest*31+got.size();
            for(int i=0;i<got.size();i++)digest=digest*31+got.get(i).entity();
        }
        return digest;
    }
    private static void benchmark(){
        var players=roster(2048,0);
        var cut=new StockPlayerSelectors.Cut(players);
        var tm=(com.sun.management.ThreadMXBean)ManagementFactory.getThreadMXBean();
        var pm=(com.sun.management.OperatingSystemMXBean)ManagementFactory.getOperatingSystemMXBean();
        System.out.printf("warmup=%016x%n",run(cut,players,3_000,0));
        int count=1_500;
        for(int round=0;round<5;round++){
            long a=tm.getCurrentThreadAllocatedBytes(),p=pm.getProcessCpuTime(),c=tm.getCurrentThreadCpuTime(),t=System.nanoTime();
            long digest=run(cut,players,count,round*37);
            long wall=System.nanoTime()-t,cpu=tm.getCurrentThreadCpuTime()-c,process=pm.getProcessCpuTime()-p,alloc=tm.getCurrentThreadAllocatedBytes()-a;
            System.out.printf(Locale.ROOT,"round=%d wall_us=%.3f thread_us=%.3f process_us=%.3f alloc_b=%.3f digest=%016x%n",round,
                    wall/(1000.0*count),cpu/(1000.0*count),process/(1000.0*count),alloc/(double)count,digest);
        }
    }
    public static void main(String[] args)throws Exception{
        if(args.length==1&&args[0].equals("--bench")){benchmark();return;}
        direct();owner();
    }
}
