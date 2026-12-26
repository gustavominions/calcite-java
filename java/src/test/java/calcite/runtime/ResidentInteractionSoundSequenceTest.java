package calcite.runtime;

import calcite.game.*;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/** Native shared level seed stream of existing stock dye, milk and age-lock sounds. */
public final class ResidentInteractionSoundSequenceTest {
    private static final ChunkPos COL=new ChunkPos(0,0);
    private static final UUID SHEEP=new UUID(916,1),BABY=new UUID(916,2),COW=new UUID(916,3),MUSHROOM=new UUID(916,4);
    private static final String[] DIMS={"minecraft:overworld","minecraft:the_nether"};
    private static final Vec3 SHEEP_AT=new Vec3(5.25,64,5.75),BABY_AT=new Vec3(8.75,64.125,9.9);
    private static void eq(Object got,Object want,String note){if(!Objects.equals(got,want))throw new AssertionError(note+": "+got+" != "+want);}
    private static Stack stack(String item,int count){return new Stack(StockItemData.id("minecraft:"+item),count,List.of());}
    private static CompoundTag row(UUID uuid,String id,Vec3 at,int age){
        var f=new LinkedHashMap<String,Tag>();f.put("id",new StringTag("minecraft:"+id));f.put("UUID",LiveItemEntities.uuidTag(uuid));
        f.put("Pos",new ListTag(6,List.of(new DoubleTag(at.x()),new DoubleTag(at.y()),new DoubleTag(at.z()))));
        f.put("Motion",new ListTag(6,List.of(new DoubleTag(0),new DoubleTag(0),new DoubleTag(0))));
        f.put("Health",new FloatTag(4));f.put("NoAI",new ByteTag((byte)1));f.put("NoGravity",new ByteTag((byte)1));
        f.put("PersistenceRequired",new ByteTag((byte)1));f.put("Age",new IntTag(age));
        if(id.equals("sheep"))f.put("Color",new ByteTag((byte)0));
        return new CompoundTag(f);
    }
    private static LiveResidentMobs.Target target(LiveItemEntities o,UUID uuid){
        return o.mobTarget(o.mobViews().stream().filter(v->v.uuid().equals(uuid)).findFirst().orElseThrow().entity()).orElseThrow();
    }
    private static Map<String,Tag> saved(ItemEntityAnvil disk,UUID uuid)throws IOException{
        return disk.read(COL).entities().stream().filter(t->uuid.equals(LiveItemEntities.uuid(t.children().get("UUID")))).findFirst().orElseThrow().children();
    }
    private static final class Realm implements AutoCloseable{
        final TicketedStockLevel level;final AutoCloseable hold;final int dim;final LiveBlockPublications pubs;final ItemEntityAnvil disk;
        LiveItemEntities owner;
        Realm(Path path,int d,LiveBlockPublications p)throws Exception{
            dim=d;pubs=p;level=ResidentWaterFallTest.level(0);hold=level.holdSpawn(COL);
            level.settleBetweenTicks();level.startWork(COL,true);level.startWork(COL,false);
            disk=new ItemEntityAnvil(path);disk.initializeIfAbsent(COL,List.of(row(SHEEP,"sheep",SHEEP_AT,0),
                    row(BABY,"pig",BABY_AT,-240),row(COW,"cow",new Vec3(2.25,64,8.5),0),
                    row(MUSHROOM,"mooshroom",new Vec3(2.25,64,7.5),0)),0,()->{});
            owner=open();eq(target(owner,SHEEP).entity(),1,"native sheep identity");
        }
        LiveItemEntities open()throws Exception{
            var o=new LiveItemEntities(new LiveItemPhysics(level,MovementShapeCatalog.builtin(),-64,320),disk,new StockEntityIds(),UUID::randomUUID);
            o.bindBodySeeds(new RegionCounters.Seeds(916L,0),()->0L);
            o.bindMooshroomSoundSeeds(pubs.soundSeeds(DIMS[dim]));o.activate(COL);return o;
        }
        @Override public void close()throws Exception{hold.close();level.close();}
    }
    private static Vec3 raw(String[] f){
        return new Vec3(Double.longBitsToDouble(Long.parseUnsignedLong(f[7])),Double.longBitsToDouble(Long.parseUnsignedLong(f[8])),
                Double.longBitsToDouble(Long.parseUnsignedLong(f[9])));
    }
    private static void checkSound(byte[] body,Vec3 at,String[] f,String note)throws Exception{
        eq(at,raw(f),note+" raw level position");
        var packet=PlaySoundPackets.decode(body);
        var holder=new PlaySoundPackets.Registered(ScalarItemStacks.builtin().stockSoundId("minecraft:"+f[3]));
        var source=PlaySoundPackets.Source.values()[Integer.parseInt(f[4])];
        float volume=Float.intBitsToFloat(Integer.parseUnsignedInt(f[10])),pitch=Float.intBitsToFloat(Integer.parseUnsignedInt(f[11]));
        long seed=Long.parseLong(f[12]);int entity=Integer.parseInt(f[5]);
        var expected=entity==-1?new PlaySoundPackets.At(holder,source,PlaySoundPackets.Position.fromBlocks(at.x(),at.y(),at.z()),volume,pitch,seed):
                new PlaySoundPackets.FromEntity(holder,source,entity,volume,pitch,seed);
        eq(packet,expected,note+" sound");
        eq(Arrays.equals(body,expected.encode()),true,note+" packet bytes");
    }
    private static void feedback(LiveItemEntities.ResidentSound sound,String[] row,boolean directActor,String why)throws Exception{
        eq(sound!=null,true,why);checkSound(sound.packet(),sound.position(),row,why);
        var e=ResidentInteractionFeedback.legacy(sound).effects().getFirst();
        eq(e.reaches(sound.position(),false,true),true,why+" nearby peer");
        eq(e.reaches(new Vec3(sound.position().x()+16,sound.position().y(),sound.position().z()),false,true),false,why+" boundary peer");
        // Native except=actor for dye/milk; age lock is sent explicitly to
        // actor before this peer fanout, so no second actor packet either.
        eq(e.reaches(sound.position(),true,true),false,why+" no duplicate/predicted actor");
        eq(Integer.parseInt(row[6]),directActor?-1:91,why+" native audience");
    }
    private static void step(Realm r,int i,Map<String,String[]> expected)throws Exception{
        var o=r.owner;String label=r.dim+"/"+i;
        var marker=expected.get(label+"/marker");
        r.pubs.stockBlockSound(DIMS[r.dim],new calcite.game.BlockPos(4,64,4),"minecraft:block.stone.place",1,1,r.pubs.soundSeeds(DIMS[r.dim]).getAsLong());
        var block=r.pubs.drain().getFirst();eq(block.dimension(),DIMS[r.dim],label);eq(block.except(),-1,label);
        checkSound(block.body(),block.effect(),marker,label+" block owner");
        var color=ScalarItemStacks.DyeColor.values()[i%16];var dye=stack(color.saved()+"_dye",1);
        var body=target(o,SHEEP);var rng=o.bodyRandomState(SHEEP);
        var held=new StockPlayInventoryOwner(null,0,()->true);held.inventory().setMenuSlot(36,dye);
        var dyed=o.dyeSheep(body,held.held());feedback(dyed,expected.get(label+"/dye"),false,label+" dye");
        eq(held.consumeHeld(dye),true,label+" existing held owner");eq(held.held(),null,label+" dye consumed");
        eq(o.bodyRandomState(SHEEP),rng,label+" no body draw");
        eq(o.dyeSheep(target(o,SHEEP),dye),null,label+" same color");
        eq(o.dyeSheep(target(o,SHEEP),stack("wheat",1)),null,label+" not dye");
        if(i==1||i==8||i==16){
            var cow=target(o,i==8?MUSHROOM:COW);eq(cow.baby(),false,label);eq(cow.health()>0,true,label);
            var inv=new StockPlayInventoryOwner(null,0,()->true);var bucket=stack("bucket",1);int hand=i==8?1:0,slot=hand==1?45:36;
            inv.inventory().setMenuSlot(slot,bucket);var plan=inv.prepareMilkBucket(hand,bucket,false);
            eq(plan!=null&&!plan.overflow(),true,label+" accepted actual milk reservation");
            var p=new Vec3(r.dim==0?1.21:2.19,64.125,8.62);
            var sound=o.milkSound(p);plan.commit().run();
            eq(inv.inventory().menuSlot(slot),stack("milk_bucket",1),label+" actual exchange");
            feedback(sound,expected.get(label+"/milk"),false,label+" milk");
        }
        if(i==1||i==9){
            if(i==9)for(int t=1;t<=40;t++)o.tick(List.of(COL),t,2); // native transient lock clock elapses
            var inv=new StockPlayInventoryOwner(null,0,()->true);var herb=stack("golden_dandelion",2);int hand=i==1?1:0,slot=hand==1?45:36;
            inv.inventory().setMenuSlot(slot,herb);inv.ingress().attach();inv.broadcastCommandInventory(ignored->{});
            var packets=new ArrayList<byte[]>();
            eq(PreparedWorldPlay.applyResidentAgeLock(o,target(o,BABY),inv,hand,stack("golden_dandelion",1),false,packets::add),null,label+" stale observed");
            eq(packets.size(),0,label+" no stale output");
            var sound=PreparedWorldPlay.applyResidentAgeLock(o,target(o,BABY),inv,hand,herb,false,packets::add);
            feedback(sound,expected.get(label+"/age"),true,label+" age lock");
            eq(Arrays.equals(packets.getFirst(),sound.packet()),true,label+" actor sound");
            eq(inv.inventory().menuSlot(slot),stack("golden_dandelion",1),label+" herb consumed");
            packets.clear();eq(PreparedWorldPlay.applyResidentAgeLock(o,target(o,BABY),inv,hand,stack("golden_dandelion",1),false,packets::add),null,label+" lock cooldown");
            eq(packets.size(),0,label+" cooldown silent");
        }
        o.flush(i+100,()->{});
        eq(saved(r.disk,SHEEP).get("Color"),new ByteTag((byte)(i%16)),label+" physical wool");
        eq(saved(r.disk,BABY).get("AgeLocked"),new ByteTag((byte)(i<9?1:0)),label+" physical lock");
    }
    public static void main(String[] args)throws Exception{
        Map<String,String[]> rows=new HashMap<>();
        try(var in=Objects.requireNonNull(ResidentInteractionSoundSequenceTest.class.getResourceAsStream("resident-interaction-sound-0a957126.tsv"));var reader=new BufferedReader(new InputStreamReader(in,StandardCharsets.US_ASCII))){
            reader.lines().map(s->s.split("\\|")).forEach(f->rows.put(f[0]+"/"+f[1]+"/"+f[2],f));
        }
        eq(rows.size(),74,"native two levels");
        var root=Files.createTempDirectory("resident-interaction-sound");var pubs=new LiveBlockPublications();
        try(var first=new Realm(root.resolve("overworld"),0,pubs);var second=new Realm(root.resolve("nether"),1,pubs)){
            for(int i=1;i<=16;i++){step(first,i,rows);step(second,i,rows);}
            for(var realm:List.of(first,second)){
                realm.owner.unload(COL);realm.owner=realm.open();
                eq(target(realm.owner,SHEEP).color(),0,"physical reopened wool");
                eq(target(realm.owner,BABY).baby(),true,"physical reopened baby");
                eq(realm.owner.mobViews().stream().filter(v->BABY.equals(v.uuid())).findFirst().orElseThrow().ageLocked(),false,"physical reopened unlock");
            }
            System.out.println("ResidentInteractionSoundSequenceTest: 74 exact ordered level sound packets, 2 independent dimensions, 32 marker/dye pairs, 6 milk exchanges, 4 age lock/unlock uses, same-color and stale/cooldown refusals, 2 physical Anvil reopens");
        }finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
}
