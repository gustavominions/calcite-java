package calcite.runtime;

import calcite.game.Aabb;
import calcite.game.BodyKinematics;
import calcite.game.ExperienceOrb;
import calcite.game.Vec3;
import calcite.wire.NbtCodec.*;
import calcite.world.ChunkPos;
import calcite.world.ItemEntityAnvil;
import calcite.world.StockItemData;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Owner flush preserves entity list order and compare-before-write failure semantics. */
public final class DirtyItemSaveOrderTest {
    private static class Level implements LiveItemEntities.World,ExperienceOrb.World {
        public boolean available(ChunkPos p){return true;}
        public LiveItemEntities.Move move(Vec3 p,Vec3 v){return new LiveItemEntities.Move(p,v,true);}
        public LiveItemEntities.Fluid fluid(Vec3 p){return LiveItemEntities.Fluid.NONE;}
        public double groundFriction(Vec3 p){return .6;}
        public int minY(){return -64;}
        public List<BodyKinematics.Contact> blocks(Aabb a){return List.of();}
    }
    private static CompoundTag unsupported(ChunkPos pos,long id){
        var m=new LinkedHashMap<String,Tag>();m.put("id",new StringTag("minecraft:armor_stand"));
        m.put("UUID",LiveItemEntities.uuidTag(new UUID(8,id)));
        m.put("Pos",new ListTag(6,List.of(new DoubleTag(pos.x()*16+2),new DoubleTag(64),new DoubleTag(pos.z()*16+2))));
        m.put("Marker",new ByteTag((byte)1));return new CompoundTag(m);
    }
    private static void check(boolean v,String m){if(!v)throw new AssertionError(m);}
    public static void main(String[] args)throws Exception{
        Path dir=Files.createTempDirectory("calcite-dirty-item-order-");
        try{
            var s=new ItemEntityAnvil(dir);var ids=new AtomicInteger();var owner=new LiveItemEntities(new Level(),s,ids::incrementAndGet,()->new UUID(9,ids.get()));
            var positions=List.of(new ChunkPos(-1,0),new ChunkPos(0,0),new ChunkPos(2,-1));
            var unknown=new LinkedHashMap<ChunkPos,CompoundTag>();var expected=new LinkedHashMap<ChunkPos,List<UUID>>();
            for(int i=0;i<positions.size();i++){
                var p=positions.get(i);var row=unsupported(p,i);unknown.put(p,row);expected.put(p,new ArrayList<>());
                check(s.initializeIfAbsent(p,List.of(row),1,()->{}),"initial row");owner.activate(p);
            }
            var stack=StockItemData.fromSavedPlay(new CompoundTag(Map.of("id",new StringTag("minecraft:apple"),"count",new IntTag(1)))).stack();
            // Interleave insertions across columns, including negative coordinates.
            for(int repeat=0;repeat<3;repeat++)for(var p:positions){
                var item=owner.drop(null,stack,new Vec3(p.x()*16+3+repeat,64,p.z()*16+3),new Vec3(0,0,0),32767).orElseThrow();expected.get(p).add(item.uuid());
            }
            owner.flush(2,()->{});check(!owner.pendingTransfers(),"successful flush clears pending");
            for(var p:positions){
                var rows=s.read(p).entities();check(rows.size()==4,"row count");check(rows.getFirst().equals(unknown.get(p)),"untouched row");
                check(rows.subList(1,4).stream().map(r->LiveItemEntities.uuid(r.children().get("UUID"))).toList().equals(expected.get(p)),"item order");
                owner.unload(p);owner.activate(p);
            }
            for(var p:positions)owner.drop(null,stack,new Vec3(p.x()*16+7,64,p.z()*16+2),new Vec3(0,0,0),32767).orElseThrow();
            var conflict=positions.getLast();var old=s.read(conflict);var extra=new ArrayList<>(old.entities());extra.add(unsupported(conflict,99));s.write(Map.of(conflict,old),Map.of(conflict,extra),3,()->{});
            var before=new LinkedHashMap<ChunkPos,ItemEntityAnvil.Snapshot>();for(var p:positions)before.put(p,s.read(p));
            try { owner.flush(4,()->{throw new AssertionError("write began before all checks");});throw new AssertionError("stale save accepted"); }
            catch(IOException expectedFailure){check(owner.pendingTransfers(),"failed save must retain pending");}
            for(var p:positions)check(s.read(p).digest().equals(before.get(p).digest()),"partial write");
            System.out.println("Dirty item saves: interleaved insertion order, unsupported row preservation, reopen and stale multi-column rollback");
        }finally{try(var files=Files.walk(dir)){for(var f:files.sorted(Comparator.reverseOrder()).toList())Files.delete(f);}}
    }
}
