package calcite.runtime;

import calcite.game.*;
import calcite.game.BlockPos;
import calcite.game.MobEffects.Active;
import calcite.game.MobEffects.Details;
import calcite.game.MobEffects.Kind;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;
import static calcite.runtime.StockSavedSlimeOwnerTest.eq;
import static calcite.runtime.StockSavedSlimeOwnerTest.vec;

/** Direct native D515 motion effects, their real timers and fall state. */
public final class StockResidentMotionEffectOwnerTest {
    private static final ChunkPos C=new ChunkPos(0,0);
    private static final UUID ID=new UUID(515,69);
    private static final Vec3 START=new Vec3(8.5,72,8.5);
    private static ListTag effects(int route){
        var out=new ArrayList<Tag>();
        if(route==0||route==3)out.add(new Active(Kind.SLOW_FALLING,4,0).saved());
        else if(route==4)out.add(new Active(Kind.SLOW_FALLING,-1,0).saved());
        if(route==1||route==3)out.add(new Active(Kind.LEVITATION,5,1).saved());
        else if(route==2){
            var e=new Active(Kind.LEVITATION,7,0);e.update(new Details(3,2));out.add(e.saved());
        }
        return new ListTag(10,out);
    }
    private static CompoundTag body(String species,int route,double vy,int mode,String refusal){
        var f=new LinkedHashMap<String,Tag>();
        f.put("id",new StringTag("minecraft:"+species));f.put("UUID",LiveItemEntities.uuidTag(ID));
        f.put("Pos",vec(START));f.put("Motion",vec(new Vec3(0,vy,0)));f.put("fall_distance",new DoubleTag(4.25));
        f.put("Health",new FloatTag(4));f.put("OnGround",new ByteTag((byte)0));f.put("PersistenceRequired",new ByteTag((byte)1));
        if(mode>=2)f.put("NoAI",new ByteTag((byte)1));if(mode%2==1)f.put("NoGravity",new ByteTag((byte)1));
        var active=effects(route);
        if(refusal.equals("mixed")){var rows=new ArrayList<>(active.elements());rows.add(new Active(Kind.JUMP_BOOST,9,1).saved());active=new ListTag(10,rows);}
        if(refusal.equals("attributes"))f.put("attributes",new ListTag(10,List.of()));
        f.put("active_effects",active);return new CompoundTag(f);
    }
    private static List<String> durations(Tag tag){
        if(tag==null)return List.of();
        var list=(ListTag)tag;var out=new ArrayList<String>();
        for(var row:list.elements()){
            var e=MobEffects.read(row).orElseThrow();
            var text=new StringBuilder().append(e.kind().id()).append(':').append(e.duration()).append(':').append(e.amplifier());
            for(var hidden:e.hidden())text.append(':').append(hidden.duration()).append(':').append(hidden.amplifier());
            out.add(text.toString());
        }
        return out;
    }
    private static void verify(LiveItemEntities owner,ItemEntityAnvil disk,String[] row)throws Exception{
        var live=owner.mobViews().getFirst();eq(live.uuid(),ID);eq(live.health(),4F);eq(live.ground(),false);
        var saved=disk.read(C).entities().getFirst().children();var p=live.position();var v=live.velocity();
        double[] vals={p.x(),p.y(),p.z(),v.x(),v.y(),v.z(),((DoubleTag)saved.get("fall_distance")).value()};
        for(int i=0;i<vals.length;i++)if(Double.doubleToRawLongBits(vals[i])!=Long.parseUnsignedLong(row[i+5]))
            throw new AssertionError(String.join(" ",row)+" actual["+i+"]="+Long.toUnsignedString(Double.doubleToRawLongBits(vals[i])));
        eq(saved.get("Pos"),vec(p));eq(saved.get("Motion"),vec(v));eq(durations(saved.get("active_effects")),Arrays.stream(row).skip(12).toList());
    }
    private static void run(TicketedStockLevel level,Path root,String species,int route,double vy,int mode,List<String[]> rows)throws Exception{
        var disk=new ItemEntityAnvil(root);disk.initializeIfAbsent(C,List.of(body(species,route,vy,mode,"")),0,()->{});
        var owner=ResidentWaterFallTest.residents(level,disk,true);
        for(int tick=1;tick<=8;tick++){
            owner.tick(List.of(C),tick,2);owner.flush(tick,()->{});verify(owner,disk,rows.get(tick-1));
            if(tick==2||tick==6){
                owner.unload(C);disk=new ItemEntityAnvil(root);owner=ResidentWaterFallTest.residents(level,disk,true);
                verify(owner,disk,rows.get(tick-1));
            }
        }
        owner.unload(C);
    }
    private static void refusal(TicketedStockLevel level,Path root,String kind)throws Exception{
        var initial=body("cow",0,-.22,2,kind);var disk=new ItemEntityAnvil(root);disk.initializeIfAbsent(C,List.of(initial),0,()->{});
        var w=level.editable(C).orElseThrow().world();
        if(kind.equals("water"))w.setBlock(8,72,8,VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag("minecraft:water")));
        var owner=ResidentWaterFallTest.residents(level,disk,true);
        owner.tick(List.of(C),1,2);owner.flush(1,()->{});
        eq(disk.read(C).entities().getFirst().children().get("active_effects"),initial.children().get("active_effects"));
        owner.unload(C);if(kind.equals("water"))w.setBlock(8,72,8,0);
    }
    public static void main(String[] args)throws Exception{
        List<String[]> rows;
        try(var in=Objects.requireNonNull(StockResidentMotionEffectOwnerTest.class.getResourceAsStream("stock-resident-motion-effect-source.tsv"))){
            rows=new String(in.readAllBytes(),java.nio.charset.StandardCharsets.US_ASCII).lines().map(s->s.split(" ")).toList();
        }
        var root=Files.createTempDirectory("stock-resident-motion-effect");int count=0;
        try(var level=ResidentWaterFallTest.level(0);var held=level.holdSpawn(C)){
            level.settleBetweenTicks();level.startWork(C,true);level.startWork(C,false);
            for(String species:List.of("cow","pig","sheep","mooshroom"))for(int route=0;route<5;route++)
                for(double vy:new double[]{-.22,.3})for(int mode=0;mode<4;mode++){
                    final int r=route,m=mode;
                    var expected=rows.stream().filter(v->v[0].equals(species)&&v[1].equals(""+r)
                            &&v[2].equals(Long.toUnsignedString(Double.doubleToRawLongBits(vy)))&&v[3].equals(""+m)).toList();
                    eq(expected.size(),8);run(level,root.resolve("case-"+count++),species,r,vy,m,expected);
                }
            for(String refusal:List.of("water","mixed","attributes"))refusal(level,root.resolve(refusal),refusal);
        }finally{try(var files=Files.walk(root)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
        System.out.println(count+" D515 stock motion-effect routes, "+(count*8)+" exact native movement/effect-chain frames, "+(count*2)+" cold Anvil re-admissions; mixed effect, custom attributes and water refusal");
    }
}
