package calcite.runtime;

import calcite.game.Aabb;
import calcite.game.BlockPos;
import calcite.game.Vec3;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;

/** Actual stock constructor receipts, native dry no-physics translation,
 * private stream continuation, physical Anvil cold roots and refusal. */
public final class StockProductionItemEscapeFixture {
    private static final String DIM="minecraft:overworld";
    private static final ChunkPos COL=new ChunkPos(80,90);
    private static final long NOW=34567L,GOLDEN=0x9e3779b97f4a7c15L;
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private static final Vec3 V=new Vec3(.08,-.03,-.12);
    private static final int[][] STEPS={{0,0,-1},{0,0,1},{-1,0,0},{1,0,0},{0,1,0}};
    private record Case(double x,double y,double z,int open,String block,boolean gravity,boolean hazard,boolean canonical){}
    private static final List<Case> CASES=List.of(
            new Case(4.5,68.375,4.5,31,"stone",true,false,true),
            new Case(8.5,68.375,4.8,2,"dirt",false,false,true),
            new Case(12.2,68.375,4.5,4,"bedrock",true,false,true),
            new Case(4.8,68.375,8.5,8,"stone",false,false,true),
            new Case(8.5,68.7,8.5,16,"dirt",true,false,true),
            new Case(12.5,68.375,8.5,0,"bedrock",false,false,true),
            new Case(4.5,68.375,12.5,31,"stone",true,true,true),
            new Case(8.5,68.375,12.5,31,"stone",false,false,false),
            new Case(12.5,68.375,12.5,31,"air",true,false,true));
    private static void eq(Object a,Object b,String why){if(!Objects.equals(a,b))throw new AssertionError(why+": "+a+" != "+b);}
    private static Vec3 at(Case c){return new Vec3(COL.x()*16+c.x,c.y,COL.z()*16+c.z);}
    private static UUID uuid(int i){return new UUID(1829,i);}
    private static BlockPos block(Vec3 p){return new BlockPos((int)Math.floor(p.x()),(int)Math.floor(p.y()),(int)Math.floor(p.z()));}
    private static BlockPos side(BlockPos p,int d){var step=STEPS[d];return p.offset(step[0],step[1],step[2]);}
    private static ListTag vec(Vec3 p){return new ListTag(6,List.of(new DoubleTag(p.x()),new DoubleTag(p.y()),new DoubleTag(p.z())));}
    private static Map<BlockPos,String> cells(){
        var map=new HashMap<BlockPos,String>();for(var c:CASES){var p=block(at(c));if(!c.block.equals("air"))map.put(p,c.block);
            for(int d=0;d<5;d++)if((c.open&(1<<d))==0)map.put(side(p,d),c.block);
            if(c.hazard)map.put(p.offset(-2,0,0),"water");}
        return map;
    }
    private static CompoundTag row(int n,Case c)throws Exception{
        var f=new LinkedHashMap<String,Tag>();f.put("id",new StringTag("minecraft:item"));f.put("UUID",LiveItemEntities.uuidTag(uuid(n)));
        f.put("Pos",vec(at(c)));f.put("Motion",vec(V));f.put("Rotation",new ListTag(5,List.of(new FloatTag(17),new FloatTag(-3.5F))));
        f.put("Health",new ShortTag((short)5));f.put("Age",new ShortTag((short)10));f.put("PickupDelay",new ShortTag((short)8));
        f.put("Item",StockItemData.toSavedPlay(new Stack(StockItemData.id("minecraft:apple"),1,List.of())));
        f.put("fall_distance",new DoubleTag(2));f.put("Fire",new ShortTag((short)0));f.put("Air",new ShortTag((short)300));
        f.put("OnGround",new ByteTag((byte)0));f.put("Invulnerable",new ByteTag((byte)0));f.put("PortalCooldown",new IntTag(0));
        if(!c.gravity)f.put("NoGravity",new ByteTag((byte)1));
        if(!c.canonical)f.put("CustomNameVisible",new ByteTag((byte)1));
        return new CompoundTag(f);
    }
    public static void prepare(Path root)throws Exception{
        for(int dx=-2;dx<=2;dx++)for(int dz=-2;dz<=2;dz++)if(dx!=0||dz!=0)
            StockProductionConstructorFixture.seed(root,DIM,new ChunkPos(COL.x()+dx,COL.z()+dz),null,List.of(),List.of());
        var dir=root.resolve("dimensions/minecraft/overworld");Files.createDirectories(dir.resolve("region"));Files.createDirectories(dir.resolve("entities"));
        var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates().size(),0);
        for(var cell:cells().entrySet()){var p=cell.getKey();palette.set(p.x()&15,p.y()&15,p.z()&15,REG.blockStates().decode(new StringTag("minecraft:"+cell.getValue())));}
        var doc=ChunkNbtDocument.createFull(COL,-4).withSection(ChunkSectionNbt.create(4).withPalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates(),palette));
        var f=new LinkedHashMap<>(doc.tag().children());f.put("isLightOn",new ByteTag((byte)1));doc=doc.withTag(new CompoundTag(f));
        try(var region=AnvilRegionFile.open(dir.resolve("region"),COL.regionX(),COL.regionZ(),true)){doc.writeTo(region,AnvilCompression.DEFLATE,1);}
        var rows=new ArrayList<CompoundTag>();for(int i=0;i<CASES.size();i++)rows.add(row(i+1,CASES.get(i)));
        new ItemEntityAnvil(dir.resolve("entities")).initializeIfAbsent(COL,rows,1,()->{});
    }
    private static long mix(long z){z=(z^(z>>>30))*0xbf58476d1ce4e5b9L;z=(z^(z>>>27))*0x94d049bb133111ebL;return z^(z>>>31);}
    private static long stream(int count){return NOW+1+GOLDEN*count;}
    private static WorldgenRandom.Legacy body(int id){var r=new WorldgenRandom.Legacy(mix(stream(id)));r.nextLong();r.nextLong();r.nextFloat();r.nextFloat();return r;}
    private static boolean collides(Vec3 p){
        var b=new Aabb(p.x()-.125,p.y(),p.z()-.125,p.x()+.125,p.y()+.25,p.z()+.125).deflate(1e-7);
        for(var entry:cells().entrySet()){var at=entry.getKey();if(!entry.getValue().equals("water")&&b.intersects(new Aabb(at.x(),at.y(),at.z(),at.x()+1.,at.y()+1.,at.z()+1.)))return true;}
        return false;
    }
    private static int nearest(Vec3 p){
        var at=block(new Vec3(p.x(),(p.y()+p.y()+.25)/2,p.z()));double x=p.x()-at.x(), y=(p.y()+p.y()+.25)/2-at.y(),z=p.z()-at.z();
        double[] dist={z,1-z,x,1-x,1-y};int result=4;double best=Double.MAX_VALUE;
        for(int d=0;d<5;d++)if(!cells().containsKey(side(at,d))&&dist[d]<best){best=dist[d];result=d;}
        return result;
    }
    private static LiveItemEntities.View view(LiveItemEntities items,int n){return items.views().stream().filter(v->v.uuid().equals(uuid(n))).findFirst().orElseThrow();}
    private static CompoundTag saved(ItemEntityAnvil store,int n)throws Exception{return store.read(COL).entities().stream().filter(r->uuid(n).equals(LiveItemEntities.uuid(r.children().get("UUID")))).findFirst().orElseThrow();}
    private static final class Model {
        Vec3 at,v;final java.util.Random random;final int id;int draws;boolean retired;
        final Case c;
        Model(Case c,Vec3 at,Vec3 v,int id){this.c=c;this.at=at;this.v=v;this.id=id;random=new java.util.Random(mix(stream(id)));random.nextLong();random.nextLong();random.nextFloat();random.nextFloat();}
        void turn(){int dir=nearest(at);float speed=random.nextFloat()*.2F+.1F;draws++;
            double vx=v.x()*.75,vy=(v.y()-(c.gravity?.04:0))*.75,vz=v.z()*.75;
            var moved=switch(dir){case 0->new Vec3(vx,vy,-speed);case 1->new Vec3(vx,vy,speed);case 2->new Vec3(-speed,vy,vz);case 3->new Vec3(speed,vy,vz);default->new Vec3(vx,speed,vz);};
            at=new Vec3(at.x()+moved.x(),at.y()+moved.y(),at.z()+moved.z());v=new Vec3(moved.x()*.98F,moved.y()*.98F,moved.z()*.98F);
        }
        void verifyRandom(WorldgenRandom.Legacy.State actual){
            var witness=new java.util.Random(mix(stream(id)));witness.nextLong();witness.nextLong();witness.nextFloat();witness.nextFloat();
            for(int i=0;i<draws;i++)witness.nextFloat();eq(WorldgenRandom.Legacy.fromState(actual).nextLong(),witness.nextLong(),"independent source continuation");
        }
    }
    public static void exercise(PreparedCohortService.TicketedWorld owner,SavedWorldStart save)throws Exception{
        var items=owner.liveItems(DIM).orElseThrow();int exact=0,cold=0;
        try(var hold=StockProductionConstructorFixture.hold(owner,DIM,COL)){
            owner.handedMillis(NOW);items.activate(COL);
            var models=new ArrayList<Model>();
            for(int n=1;n<=CASES.size();n++){
                var c=CASES.get(n-1);var actual=view(items,n);eq(actual.entity(),n,"physical source allocation");
                boolean selected=c.canonical&&!c.block.equals("air");
                eq(items.bodyRandomState(uuid(n)),selected?Optional.of(body(n).snapshot()):Optional.empty(),"constructor post bob/yaw receipt "+n);
                eq(Float.floatToRawIntBits(actual.yaw()),Float.floatToRawIntBits(17F),"saved yaw overlay");
                if(n<=6)models.add(new Model(c,actual.position(),actual.velocity(),n));
            }
            eq(save.stockConstructorSeeds().snapshot().next(),stream(CASES.size()),"once per root");
            for(int t=1;t<=3;t++){
                items.tick(List.of(COL),owner.gameTime()+t,2);items.flush(t+1,()->{});
                for(int n=1;n<=6;n++){
                    var m=models.get(n-1);if(m.retired)continue;
                    if(!collides(m.at)){m.retired=true;eq(items.bodyRandomState(uuid(n)),Optional.empty(),"air exit retires private stream");continue;}
                    m.turn();var actual=view(items,n);eq(actual.position(),m.at,"native dry no-physics position "+n+" turn "+t);
                    eq(actual.velocity(),m.v,"native dry drag "+n+" turn "+t);eq(actual.onGround(),false,"airborne collision stays ungrounded");
                    m.verifyRandom(items.bodyRandomState(uuid(n)).orElseThrow());
                    var row=saved(save.stockEntityStorage(DIM),n);eq(row.children().get("Pos"),vec(m.at),"physical move");
                    eq(row.children().get("Motion"),vec(m.v),"physical motion");eq(row.children().get("Age"),new ShortTag((short)(10+t)),"native age");
                    eq(row.children().get("PickupDelay"),new ShortTag((short)(8-t)),"native pickup countdown");eq(row.children().get("fall_distance"),new DoubleTag(2),"native no-physics fall retained");
                    exact++;
                }
                eq(items.bodyRandomState(uuid(7)),Optional.empty(),"nearby water retires private stream; no hazard RNG guessed");
                eq(items.bodyRandomState(uuid(8)),Optional.empty(),"noncanonical saved state remains legacy");
                eq(items.bodyRandomState(uuid(9)),Optional.empty(),"ordinary air item remains legacy");
                eq(save.stockConstructorSeeds().snapshot().next(),stream(CASES.size()),"ticks reserve no more constructor draws");
            }
            items.unload(COL);items.activate(COL);
            // A true cold body uses a new native constructor seed. Only a still
            // colliding, canonical saved root can earn another private stream.
            var coldModels=new LinkedHashMap<Integer,Model>();
            for(int n=1;n<=6;n++){
                var actual=view(items,n);eq(actual.entity(),CASES.size()+n,"cold entity identity");
                var expected=collides(actual.position())?Optional.of(body(actual.entity()).snapshot()):Optional.empty();
                eq(items.bodyRandomState(uuid(n)),expected,"cold private receipt "+n);if(expected.isPresent()){cold++;coldModels.put(n,new Model(CASES.get(n-1),actual.position(),actual.velocity(),actual.entity()));}
            }
            eq(save.stockConstructorSeeds().snapshot().next(),stream(2*CASES.size()),"cold exact allocation count");
            items.tick(List.of(COL),owner.gameTime()+4,2);items.flush(5,()->{});
            for(var entry:coldModels.entrySet()){
                var m=entry.getValue();m.turn();var actual=view(items,entry.getKey());
                eq(actual.position(),m.at,"cold actual native escape using renewed constructor");eq(actual.velocity(),m.v,"cold actual drag");
                m.verifyRandom(items.bodyRandomState(uuid(entry.getKey())).orElseThrow());
                eq(saved(save.stockEntityStorage(DIM),entry.getKey()).children().get("Age"),new ShortTag((short)14),"cold physical age");exact++;
            }
            if(exact<13||cold<1)throw new AssertionError("insufficient physical escape/cold coverage "+exact+"/"+cold);
            items.drop(null,new Stack(StockItemData.id("minecraft:apple"),1,List.of()),new Vec3(COL.x()*16+2.5,75,COL.z()*16+2.5),new Vec3(0,0,0),0).orElseThrow();
            var created=items.views().stream().filter(v->v.entity()==2*CASES.size()+1).findFirst().orElseThrow();
            eq(items.bodyRandomState(created.uuid()),Optional.empty(),"fresh drop remains legacy");
        }
        System.out.println("actual factory stock saved item: "+exact+" exact dry escape turns, "+cold+" physical cold collision receipts, hazard/noncanonical/air refusals, no seeded fresh drops");
    }
    public static void legacy(PreparedCohortService.TicketedWorld owner,SavedWorldStart save)throws Exception{
        try(var hold=StockProductionConstructorFixture.hold(owner,DIM,COL)){
            var items=owner.liveItems(DIM).orElseThrow();items.activate(COL);
            for(int n=1;n<=CASES.size();n++)eq(items.bodyRandomState(uuid(n)),Optional.empty(),"recorded constructor mode disabled");
            eq(save.stockConstructorSeeds().snapshot().next(),0L,"recording consumes no shared resident seed");
        }
    }
}
