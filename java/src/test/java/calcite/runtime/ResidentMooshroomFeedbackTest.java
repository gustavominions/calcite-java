package calcite.runtime;

import calcite.game.Vec3;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.ChunkPos;
import calcite.world.ItemEntityAnvil;
import calcite.world.StockItemData;
import java.io.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.function.LongSupplier;

/** Existing ordinary mooshroom feed and filled-bowl exchange, actual held entity and inventory owners. */
public final class ResidentMooshroomFeedbackTest {
    private static final ChunkPos COL=new ChunkPos(0,0);
    private static final UUID MOB=new UUID(179,1);
    private static final Vec3 AT=new Vec3(8.25,64.125,8.75);
    private static final String[] FLOWERS={"dandelion","golden_dandelion","torchflower","poppy","blue_orchid","allium","azure_bluet",
            "red_tulip","orange_tulip","white_tulip","pink_tulip","oxeye_daisy","cornflower","wither_rose","lily_of_the_valley",
            "open_eyeblossom","closed_eyeblossom","dandelion","dandelion","dandelion","dandelion","stone"};
    private static void eq(Object got,Object want,String row){if(!Objects.equals(got,want))throw new AssertionError(row+": "+got+" != "+want);}
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    private static Stack stack(String type,int count){return new Stack(StockItemData.id("minecraft:"+type),count,List.of());}
    private static ListTag vec(double x,double y,double z){return new ListTag(6,List.of(new DoubleTag(x),new DoubleTag(y),new DoubleTag(z)));}
    private static CompoundTag row(int scene){
        var tags=new LinkedHashMap<String,Tag>();
        tags.put("id",new StringTag("minecraft:mooshroom"));tags.put("UUID",LiveItemEntities.uuidTag(MOB));
        tags.put("Type",new StringTag(scene==18?"red":"brown"));tags.put("Pos",vec(AT.x(),AT.y(),AT.z()));tags.put("Motion",vec(0,0,0));
        tags.put("Age",new IntTag(scene==19?-1000:0));tags.put("Health",new FloatTag(scene==20?0:10));
        if(scene==20)tags.put("DeathTime",new ShortTag((short)1));
        tags.put("Silent",new ByteTag((byte)(scene==17?1:0)));tags.put("NoAI",new ByteTag((byte)1));
        tags.put("NoGravity",new ByteTag((byte)1));tags.put("PersistenceRequired",new ByteTag((byte)1));
        return new CompoundTag(tags);
    }
    private static final class Seeds implements LongSupplier {
        int count;public long getAsLong(){return 0x1234567800000000L+(++count);}
    }
    private static LiveItemEntities open(TicketedStockLevel level,ItemEntityAnvil disk,Seeds seeds)throws Exception{
        var physics=new LiveItemPhysics(level,calcite.game.MovementShapeCatalog.builtin(),-64,320);
        var owner=new LiveItemEntities(physics,disk,new StockEntityIds(),UUID::randomUUID);
        owner.bindMooshroomSoundSeeds(seeds);owner.activate(COL);return owner;
    }
    private static boolean bool(String s){return s.equals("1");}
    private static int integer(String s){return Integer.parseInt(s);}
    private static long bits(double v){return Double.doubleToRawLongBits(v);}
    private static void num(double got,String raw,String why){eq(bits(got),Long.parseUnsignedLong(raw),why);}
    private static void flt(float got,String raw,String why){eq(Float.floatToRawIntBits(got),Integer.parseUnsignedInt(raw),why);}
    private static Vec3 raw(String[] r,int p){return new Vec3(Double.longBitsToDouble(Long.parseUnsignedLong(r[p])),
            Double.longBitsToDouble(Long.parseUnsignedLong(r[p+1])),Double.longBitsToDouble(Long.parseUnsignedLong(r[p+2])));}
    private static void saved(ItemEntityAnvil disk,LiveItemEntities owner,String[] expected,int time)throws Exception{
        owner.flush(time,()->{});var entity=disk.read(COL).entities().getFirst().children();
        var value=entity.get("stew_effects");
        if(expected[5].equals("-"))eq(value,null,"actual held stew field absent");
        else eq(value,new ListTag(10,List.of(new CompoundTag(Map.of("id",new StringTag(expected[5]),"duration",
                new IntTag(integer(expected[6])))))),"actual held stew effect");
    }
    private static void resultStack(Stack stack,String[] expected){
        eq(StockItemData.name(stack.item()),expected[7],"actual bowl result");
        if(expected[8].equals("-"))eq(stack.patch(),List.of(),"ordinary stew component absence");
        else{
            var stew=(ScalarItemStacks.StewEffects)ScalarItemStacks.builtin().effective(stack,ScalarItemStacks.Component.SUSPICIOUS_STEW_EFFECTS);
            eq(stew.effects().size(),1,"actual result effect count");
            var effect=stew.effects().getFirst();eq("minecraft:"+effect.kind().path(),expected[8],"actual result effect");
            eq(effect.duration(),integer(expected[9]),"actual result duration");
        }
    }
    private record Witness(ResidentInteractionFeedback.Effect particle,ResidentInteractionFeedback.Effect eat,
                           ResidentInteractionFeedback.Effect milk){}
    private static ResidentInteractionFeedback.Effect[] feedback(ResidentInteractionFeedback value,List<String[]> rows,Seeds seeds,int prior)throws Exception{
        if(value==null){eq(rows.size(),0,"no native feedback");eq(seeds.count,prior,"no seed consumed");return new ResidentInteractionFeedback.Effect[0];}
        eq(value.effects().size(),rows.size(),"ordered feedback count");int soundDraws=0;
        for(int i=0;i<rows.size();i++){
            var r=rows.get(i);var effect=value.effects().get(i);String note=String.join("|",r);
            check(effect.includeActor(),note+" includes acting player");
            if(r[0].equals("particle")){
                var p=PlayParticlePackets.decode(effect.packet());
                eq(p.particle().type().key(),r[3],note);
                eq(p.count(),integer(r[4]),note);
                eq(p.particle().options(),bool(r[5])?new PlayParticlePackets.Spell(-1,1):PlayParticlePackets.Simple.INSTANCE,note);
                num(p.x(),r[6],note);num(p.y(),r[7],note);num(p.z(),r[8],note);
                flt(p.xDist(),r[9],note);flt(p.yDist(),r[10],note);flt(p.zDist(),r[11],note);
                flt(p.xMaxSpeed(),r[12],note);flt(p.yMaxSpeed(),r[13],note);flt(p.zMaxSpeed(),r[14],note);
                eq(p.randomization().ordinal(),integer(r[15]),note);
                eq(p.overrideLimiter(),false,note);eq(p.alwaysShow(),false,note);
                eq(effect.at(),raw(r,6),note);eq(effect.radius(),32.0,note);check(effect.centered(),note);
            }else{
                var s=(PlaySoundPackets.At)PlaySoundPackets.decode(effect.packet());
                eq(s.holder(),new PlaySoundPackets.Registered(ScalarItemStacks.builtin().stockSoundId("minecraft:"+r[3])),note);
                eq(s.source().ordinal(),integer(r[4]),note);var pos=raw(r,5);
                eq(s.position(),PlaySoundPackets.Position.fromBlocks(pos.x(),pos.y(),pos.z()),note);
                flt(s.volume(),r[8],note);flt(s.pitch(),r[9],note);
                eq(s.seed(),0x1234567800000000L+prior+(++soundDraws),note);
                eq(effect.at(),pos,note);num(effect.radius(),r[10],note);eq(effect.centered(),false,note);
            }
        }
        eq(seeds.count,prior+soundDraws,"exact scoped sound allocations");
        return value.effects().toArray(ResidentInteractionFeedback.Effect[]::new);
    }
    private static Witness scene(TicketedStockLevel level,Path dir,int scene,List<String> nativeRows)throws Exception{
        var disk=new ItemEntityAnvil(dir);disk.initializeIfAbsent(COL,List.of(row(scene)),0,()->{});
        var soundSeeds=new Seeds();var owner=open(level,disk,soundSeeds);
        int hand=scene%2,slot=hand==0?36:45;
        boolean creative=scene%3==1;
        var inventory=new StockPlayInventoryOwner(null,0,()->true);
        inventory.inventory().setMenuSlot(slot,stack(FLOWERS[scene],2));
        var updates=new ArrayList<byte[]>();ResidentInteractionFeedback.Effect particle=null,eat=null,milk=null;
        for(int phase=0;phase<4;phase++){
            final int thisPhase=phase;
            var rows=nativeRows.stream().map(line->line.split("\\|")).filter(r->!r[0].equals("viewer")
                    &&integer(r[1])==scene&&integer(r[2])==thisPhase).toList();
            var expected=rows.getFirst();eq(expected[0],"action","native row order");boolean succeeds=bool(expected[3]),used=bool(expected[4]);
            var view=owner.mobViews().getFirst();var target=owner.mobTarget(view.entity()).orElse(null);
            int prior=soundSeeds.count;ResidentInteractionFeedback got=null;
            if(phase<2){
                Stack before=inventory.inventory().menuSlot(slot);
                int outputCount=updates.size();
                if(target!=null){
                    // Wrong observed hand contents must not mutate the held entity or allocate feedback.
                    eq(PreparedWorldPlay.feedResidentMooshroom(owner,target,inventory,hand,stack("wheat",1),creative,updates::add),
                            null,"stale observed stack");
                    got=PreparedWorldPlay.feedResidentMooshroom(owner,target,inventory,hand,before,creative,updates::add);
                }
                eq(got!=null,succeeds,"actual flower interaction result");
                Stack after=inventory.inventory().menuSlot(slot);
                eq(after.count(),before.count()-(used&&!creative?1:0),"actual creative/survival item consumption");
                eq(updates.size()-outputCount,used&&!creative?1:0,"inventory output");
            }else if(target!=null){
                // Same existing stock filled-container plan and mooshroom commit
                // as PreparedWorldPlay.milkResident, no preview draw or stale state.
                inventory.inventory().setMenuSlot(slot,stack("bowl",1));
                var observed=inventory.inventory().menuSlot(slot);
                var plan=owner.mushroomStew(target);
                eq(plan!=null,succeeds,"actual bowl admission");
                eq(soundSeeds.count,prior,"preview consumes no level seed");
                if(succeeds){
                    resultStack(plan.stack(),expected);
                    var exchange=inventory.prepareFilledContainer(hand,observed,false,"minecraft:bowl",plan.stack());
                    check(exchange!=null&&!exchange.overflow(),"ordinary fill reservation refused");
                    exchange.commit().run();eq(inventory.inventory().menuSlot(slot),plan.stack(),"real bowl exchange");
                    got=owner.finishMushroomStew(target,plan);
                }
            }else eq(succeeds,false,"dead target must be refused");
            var effects=feedback(got,rows.subList(1,rows.size()),soundSeeds,prior);
            if(scene==0&&phase==0){particle=effects[0];eat=effects[1];}
            if(scene==0&&phase==2)milk=effects[0];
            saved(disk,owner,expected,phase+1);
            if(phase==0){
                // Physical entity storage keeps the actual effect/full
                // state across reload, including the silent/refused cases.
                disk=new ItemEntityAnvil(dir);owner=open(level,disk,soundSeeds);
            }
        }
        return scene==0?new Witness(particle,eat,milk):null;
    }
    public static void main(String[] args)throws Exception{
        List<String> nativeRows;
        try(var in=Objects.requireNonNull(ResidentMooshroomFeedbackTest.class.getResourceAsStream("resident-mooshroom-feedback-0a957126.tsv"));
            var read=new BufferedReader(new InputStreamReader(in,StandardCharsets.US_ASCII))){nativeRows=read.lines().toList();}
        eq(nativeRows.size(),187,"native receipt rows");
        var dir=Files.createTempDirectory("resident-mooshroom-feedback");
        try(var level=ResidentWaterFallTest.level(0);var hold=level.holdSpawn(COL)){
            level.settleBetweenTicks();level.startWork(COL,true);level.startWork(COL,false);
            Witness witness=null;
            for(int s=0;s<FLOWERS.length;s++){
                var got=scene(level,dir.resolve("scene-"+s),s,nativeRows);if(s==0)witness=got;
            }
            check(witness!=null,"missing actual feedback packets");
            for(var line:nativeRows){
                var r=line.split("\\|");if(!r[0].equals("viewer"))continue;
                var viewer=raw(r,2);boolean inLevel=!bool(r[5]);
                for(boolean actor:List.of(false,true)){
                    eq(witness.particle().reaches(viewer,actor,inLevel),bool(r[6]),line+" particle audience");
                    eq(witness.eat().reaches(viewer,actor,inLevel),bool(r[7]),line+" eat audience");
                    eq(witness.milk().reaches(viewer,actor,inLevel),bool(r[8]),line+" milk audience");
                }
            }
            var legacy=ResidentInteractionFeedback.legacy(new LiveItemEntities.ResidentSound(AT,new byte[]{1}));
            check(!legacy.effects().getFirst().reaches(AT,true,true)&&legacy.effects().getFirst().reaches(AT,false,true),"legacy actor routing changed");
        }finally{try(var paths=Files.walk(dir)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
        System.out.println("ResidentMooshroomFeedbackTest: 88 native interactions, 91 real ordered particle/sound packets, 8 native audience rows, 22 physical effect reopens");
    }
}
