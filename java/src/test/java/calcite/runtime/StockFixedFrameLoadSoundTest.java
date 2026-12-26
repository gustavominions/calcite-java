package calcite.runtime;

import calcite.game.Vec3;
import calcite.wire.NbtCodec.*;
import calcite.wire.PlaySoundPackets;
import calcite.world.ChunkPos;
import calcite.world.ItemEntityAnvil;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Actual admitted fixed frame rows emit their native positional sound before the next row. */
public final class StockFixedFrameLoadSoundTest {
    private static final String DIM="minecraft:overworld";
    private static final ChunkPos A=new ChunkPos(0,0),B=new ChunkPos(-1,-1);
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    private static ListTag pos(double x,double y,double z){return new ListTag(6,List.of(new DoubleTag(x),new DoubleTag(y),new DoubleTag(z)));}
    private static CompoundTag stack(String kind,Integer map){
        var tag=new LinkedHashMap<String,Tag>();tag.put("id",new StringTag("minecraft:"+kind));tag.put("count",new IntTag(3));
        if(map!=null)tag.put("components",new CompoundTag(Map.of("minecraft:map_id",new IntTag(map))));
        return new CompoundTag(tag);
    }
    private static CompoundTag row(int n,boolean glow,int facing,double x,double y,double z,
                                   int ax,int ay,int az,CompoundTag item,boolean silent){
        var m=new LinkedHashMap<String,Tag>();
        m.put("id",new StringTag(glow?"minecraft:glow_item_frame":"minecraft:item_frame"));
        m.put("UUID",LiveItemEntities.uuidTag(new UUID(2026,900+n)));
        m.put("Pos",pos(x,y,z));m.put("Motion",pos(0,0,0));m.put("block_pos",new IntArrayTag(new int[]{ax,ay,az}));
        m.put("Facing",new ByteTag((byte)facing));m.put("Fixed",new ByteTag((byte)1));m.put("ItemRotation",new ByteTag((byte)2));
        if(item!=null)m.put("Item",item);if(silent)m.put("Silent",new ByteTag((byte)1));
        return new CompoundTag(m);
    }
    private record Expected(int allocated,Vec3 at,byte[] bytes){}
    private static List<Expected> fixture()throws IOException{
        var out=new ArrayList<Expected>();var src=Objects.requireNonNull(StockFixedFrameLoadSoundTest.class.getResourceAsStream("stock-fixed-frame-load-sounds.tsv"));
        try(var r=new BufferedReader(new InputStreamReader(src,java.nio.charset.StandardCharsets.US_ASCII))){
            for(String line;(line=r.readLine())!=null;){
                var p=line.split(" ");out.add(new Expected(Integer.parseInt(p[0]),new Vec3(Double.parseDouble(p[1]),Double.parseDouble(p[2]),Double.parseDouble(p[3])),HexFormat.of().parseHex(p[4])));
            }
        }
        check(out.size()==6,"source fixture count");return out;
    }
    public static void main(String[] args)throws Exception{
        var expected=fixture();var dir=Files.createTempDirectory("stock-fixed-frame-load-sound");
        try{
            var ordinary=stack("apple",null);var map=stack("filled_map",5);
            var rowsA=List.of(
                    row(0,false,5,2.2,64.7,2.8,4,65,3,ordinary,false),
                    row(1,true,2,6.5,64.5,2.5,6,64,2,ordinary,true),
                    row(2,false,1,9.5,63.5,3.5,9,63,3,null,false),
                    row(3,true,0,12.9,68.1,5.5,11,66,3,map,false),
                    row(4,true,5,12.5,64.5,8.5,12,64,8,stack("filled_map",99),false));
            var rowsB=List.of(row(5,true,4,-14.25,63.25,-11.75,-16,63,-11,ordinary,false));
            var store=new ItemEntityAnvil(dir);store.initializeIfAbsent(A,rowsA,1,()->{});store.initializeIfAbsent(B,rowsB,1,()->{});
            var beforeA=store.read(A);var beforeB=store.read(B);var allocated=new AtomicInteger(100);var heard=new AtomicInteger();
            class Space implements LiveItemEntities.World,calcite.game.ExperienceOrb.World{
                public boolean available(ChunkPos p){return p.equals(A)||p.equals(B);}
                public LiveItemEntities.Move move(Vec3 position,Vec3 velocity){throw new AssertionError("passive frames do not move");}
                public LiveItemEntities.Fluid fluid(Vec3 p){return LiveItemEntities.Fluid.NONE;}
                public double groundFriction(Vec3 p){return .6;}
                public int minY(){return 0;}
                public java.util.List<calcite.game.BodyKinematics.Contact> blocks(calcite.game.Aabb box){return List.of();}
            }
            var world=new Space();
            var owner=new LiveItemEntities(world,store,allocated::incrementAndGet,()->{throw new AssertionError("saved UUID");});
            owner.bindFixedFrameTracking(id->id==5,stack->{});
            var publications=new LiveBlockPublications();var seeds=publications.soundSeeds(DIM);
            publications.bindFrameLoadSounds(packet->{
                var e=expected.get(heard.getAndIncrement());
                check(allocated.get()==e.allocated(),"immediate native per-row send order");
                check(packet.dimension().equals(DIM)&&packet.effect().equals(e.at())&&packet.radius()==16&&packet.except()==-1,"native precise position/range");
                check(Arrays.equals(packet.body(),e.bytes()),"exact source-format packet "+e.allocated());
                try{check(PlaySoundPackets.decode(packet.body()) instanceof PlaySoundPackets.At s&&s.source()==PlaySoundPackets.Source.NEUTRAL
                        &&s.volume()==1&&s.pitch()==1,"registered positional neutral frame sound");}
                catch(IOException failure){throw new UncheckedIOException(failure);}
            });
            owner.bindFixedFrameLoadSounds(sound->publications.fixedFrameLoadSound(DIM,sound.at(),sound.glow(),seeds.getAsLong()));
            for(int round=0;round<2;round++){
                owner.activate(A);check(heard.get()==round*3+2&&allocated.get()==104+round*5,"silent, empty and unsupported row sound suppression");
                owner.activate(A);check(heard.get()==round*3+2,"held column never repeats load sound");
                owner.activate(B);check(heard.get()==round*3+3&&allocated.get()==105+round*5,"negative coordinate body load source");
                check(publications.drain().isEmpty(),"sound is immediate, not deferred past peer pairing");
                var tracker=new FixedFrameTracker();check(!tracker.refresh(owner,new Vec3(2,64,2),2,p->true,p->true).isEmpty(),"actual frame pairing still available after sound");
                owner.unload(A);owner.unload(B);
                if(round==0){
                    // A real intervening level sound and an unrelated dimension.
                    publications.soundSeeds("minecraft:the_end").getAsLong();
                    publications.itemHoneySound(DIM,new Vec3(1,63,1),publications.soundSeeds(DIM).getAsLong());
                    var ordinarySound=publications.drain();
                    check(ordinarySound.size()==1&&PlaySoundPackets.decode(ordinarySound.getFirst().body()) instanceof PlaySoundPackets.At s
                            &&s.seed()==0xf88bb8a8724c81ecL,"same-level fourth seed belongs to ordinary sound");
                }
            }
            var afterA=store.read(A);var afterB=store.read(B);
            check(beforeA.digest().equals(afterA.digest())&&beforeA.entities().equals(afterA.entities())
                    &&beforeB.digest().equals(afterB.digest())&&beforeB.entities().equals(afterB.entities()),"physical rows unchanged");
        }finally{try(var files=Files.walk(dir)){for(var file:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(file);}}
        System.out.println("fixed frame load sound: 6 source-format positional NEUTRAL bodies; immediate row ID/seed order; silent/empty/unsupported no draws; negative coordinates and physical reactivation exact");
    }
}
