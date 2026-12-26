package calcite.runtime;

import calcite.game.*;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/** The actual stock early customServerAiStep and late Animal.aiStep are separate. */
public final class ResidentEarlyLoveTest {
    private static final ChunkPos COL=new ChunkPos(0,0);
    private static final UUID BODY=new UUID(884,1),CAUSE=new UUID(190,72),FEEDER=new UUID(190,73);
    private static final String[] TYPES={"cow","mooshroom","pig","sheep","chicken"};
    private static final String[] FOODS={"wheat","wheat","carrot","wheat","wheat_seeds"};
    private record Case(int age,int love,boolean locked){}
    private static final List<Case> CASES=List.of(new Case(-1,51,false),new Case(1,51,false),
            new Case(-2,21,false),new Case(2,21,false),new Case(0,11,false),new Case(0,-5,false),
            new Case(-1,51,true),new Case(1,1,false),new Case(0,0,false));
    private static void eq(Object got,Object want,String why){if(!Objects.equals(got,want))throw new AssertionError(why+": "+got+" != "+want);}
    private static CompoundTag row(int type,int noAi,Case c){
        var fields=new LinkedHashMap<String,Tag>();
        fields.put("id",new StringTag("minecraft:"+TYPES[type]));fields.put("UUID",LiveItemEntities.uuidTag(BODY));
        fields.put("Pos",new ListTag(6,List.of(new DoubleTag(8.5),new DoubleTag(75),new DoubleTag(8.5))));
        fields.put("Motion",new ListTag(6,List.of(new DoubleTag(0),new DoubleTag(0),new DoubleTag(0))));
        fields.put("Health",new FloatTag(4));fields.put("OnGround",new ByteTag((byte)0));
        fields.put("NoGravity",new ByteTag((byte)1));fields.put("NoAI",new ByteTag((byte)noAi));
        fields.put("Age",new IntTag(c.age()));fields.put("AgeLocked",new ByteTag((byte)(c.locked()?1:0)));
        fields.put("InLove",new IntTag(c.love()));fields.put("LoveCause",LiveItemEntities.uuidTag(CAUSE));fields.put("PersistenceRequired",new ByteTag((byte)1));
        if(type==4)fields.put("EggLayTime",new IntTag(5000));
        return new CompoundTag(fields);
    }
    private static LiveItemEntities open(TicketedStockLevel level,ItemEntityAnvil disk)throws Exception{
        var o=new LiveItemEntities(new LiveItemPhysics(level,MovementShapeCatalog.builtin(),-64,320),disk,new StockEntityIds(),UUID::randomUUID);
        o.activate(COL);return o;
    }
    private static LiveResidentMobs.Target target(LiveItemEntities o){return o.mobTarget(o.mobViews().getFirst().entity()).orElseThrow();}
    private static Map<String,Tag> saved(ItemEntityAnvil disk)throws IOException{
        return disk.read(COL).entities().stream().filter(t->BODY.equals(LiveItemEntities.uuid(t.children().get("UUID")))).findFirst().orElseThrow().children();
    }
    private static void verify(LiveItemEntities o,ItemEntityAnvil disk,int age,int love,UUID cause,int time,String label)throws Exception{
        o.flush(time,()->{});var f=saved(disk);
        eq(f.get("Age"),new IntTag(age),label+" age");
        eq(f.get("InLove"),new IntTag(love),label+" love");
        eq(f.get("LoveCause"),LiveItemEntities.uuidTag(cause),label+" cause");
        eq(o.mobViews().getFirst().baby(),age<0,label+" baby presentation");
    }
    private static void scene(TicketedStockLevel level,Path dir,int type,int noAi,int i,List<String[]> vectors)throws Exception{
        var c=CASES.get(i);var disk=new ItemEntityAnvil(dir);
        disk.initializeIfAbsent(COL,List.of(row(type,noAi,c)),0,()->{});
        var o=open(level,disk);int age=c.age(),love=c.love();
        String label=TYPES[type]+" noAI="+noAi+" case="+i;
        for(int t=1;t<=3;t++){
            o.tick(List.of(COL),t,2);
            var f=vectors.get((noAi*CASES.size()+i)*4+t-1);
            eq(f[0],Integer.toString(noAi),label);eq(f[1],Integer.toString(i),label);eq(f[2],Integer.toString(t),label);
            age=Integer.parseInt(f[3]);love=Integer.parseInt(f[4]);verify(o,disk,age,love,CAUSE,t,label+" turn "+t);
        }
        // Physical close/reopen before the real ordinary food interaction.
        var reopened=open(level,new ItemEntityAnvil(dir));eq(reopened.mobViews().getFirst().uuid(),BODY,label);
        verify(reopened,disk,age,love,CAUSE,4,label+" reopen");
        var f=vectors.get((noAi*CASES.size()+i)*4+3);eq(f[2],"feed",label);eq(Integer.parseInt(f[3]),age,label);
        int feeds=Integer.parseInt(f[4]);
        if(feeds<0)return; // no baby feeding projection
        var meal=new Stack(StockItemData.id("minecraft:"+FOODS[type]),1,List.of());
        var result=reopened.feedMob(target(reopened),meal,FEEDER);
        eq(result,feeds==1?AnimalGrowth.Feeding.STARTED_LOVE:AnimalGrowth.Feeding.PASS,label+" refeed");
        verify(reopened,disk,age,feeds==1?600:love,feeds==1?FEEDER:CAUSE,5,label+" feeding save");
    }
    public static void main(String[] args)throws Exception{
        List<String[]> vectors;
        try(var in=Objects.requireNonNull(ResidentEarlyLoveTest.class.getResourceAsStream("resident-early-love-0a957126.tsv"));var r=new BufferedReader(new InputStreamReader(in,StandardCharsets.US_ASCII))){
            vectors=r.lines().map(s->s.split("\\|")).toList();
        }
        eq(vectors.size(),72,"native projection");
        var root=Files.createTempDirectory("resident-early-love");
        try(var level=ResidentWaterFallTest.level(0);var hold=level.holdSpawn(COL)){
            level.settleBetweenTicks();level.startWork(COL,true);level.startWork(COL,false);
            for(int type=0;type<TYPES.length;type++)for(int n=0;n<2;n++)for(int i=0;i<CASES.size();i++)scene(level,root.resolve(type+"-"+n+"-"+i),type,n,i,vectors);
            System.out.println("ResidentEarlyLoveTest: 5 stock species, 90 physical entity reopens, 270 native age/love turns, 80 ordinary feed decisions");
        }finally{try(var p=Files.walk(root)){for(var f:p.sorted(Comparator.reverseOrder()).toList())Files.delete(f);}}
    }
}
