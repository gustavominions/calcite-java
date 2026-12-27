package calcite.runtime;

import calcite.game.Aabb;
import calcite.game.BlockPos;
import calcite.game.Vec3;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;

/** Actual stock constructor receipts, native dry orb collision translation,
 * private stream continuation, physical Anvil cold roots and refusal. */
public final class StockProductionOrbEscapeFixture {
    private static final String DIM="minecraft:overworld";
    private static final ChunkPos COL=new ChunkPos(80,90);
    private static final long NOW=34567L,GOLDEN=0x9e3779b97f4a7c15L;
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private static final Vec3 V=new Vec3(.08,-.03,-.12);
    private static final int[][] STEPS={{0,0,-1},{0,0,1},{-1,0,0},{1,0,0},{0,1,0}};
    private record Case(double x,double y,double z,int open,String block,boolean gravity,boolean hazard,boolean canonical){}
    private static final List<Case> CASES=List.of(
            new Case(4.5,68.25,4.5,31,"stone",true,false,true),
            new Case(8.5,68.25,4.8,2,"dirt",false,false,true),
            new Case(12.3,68.25,4.5,4,"bedrock",true,false,true),
            new Case(4.7,68.25,8.5,8,"stone",false,false,true),
            new Case(8.5,68.45,8.5,16,"dirt",true,false,true),
            new Case(12.5,68.3,8.5,0,"bedrock",false,false,true),
            new Case(4.5,68.25,12.5,31,"stone",true,true,true),
            new Case(8.5,68.25,12.5,31,"stone",false,false,false),
            new Case(12.98,68.25,12.5,31,"stone",true,false,true));
    private static void eq(Object a,Object b,String why){if(!Objects.equals(a,b))throw new AssertionError(why+": "+a+" != "+b);}
    private static Vec3 at(Case c){return new Vec3(COL.x()*16+c.x,c.y,COL.z()*16+c.z);}
    private static UUID uuid(int i){return new UUID(1785,i);}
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
        var f=new LinkedHashMap<String,Tag>();f.put("id",new StringTag("minecraft:experience_orb"));f.put("UUID",LiveItemEntities.uuidTag(uuid(n)));
        f.put("Pos",vec(at(c)));f.put("Motion",vec(n==9?new Vec3(.3,0,0):V));f.put("Rotation",new ListTag(5,List.of(new FloatTag(17),new FloatTag(-3.5F))));
        f.put("Health",new ShortTag((short)5));f.put("Age",new ShortTag((short)10));f.put("Value",new ShortTag((short)(c.canonical?3:0)));f.put("Count",new IntTag(1));
        f.put("fall_distance",new DoubleTag(2));f.put("Fire",new ShortTag((short)0));f.put("Air",new ShortTag((short)300));
        f.put("OnGround",new ByteTag((byte)0));f.put("Invulnerable",new ByteTag((byte)0));f.put("PortalCooldown",new IntTag(0));
        if(!c.gravity)f.put("NoGravity",new ByteTag((byte)1));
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
    private static WorldgenRandom.Legacy body(int id){var r=new WorldgenRandom.Legacy(mix(stream(id)));r.nextLong();r.nextLong();return r;}
    private static Aabb box(Vec3 p){return new Aabb(p.x()-.25,p.y(),p.z()-.25,p.x()+.25,p.y()+.5,p.z()+.25);}
    private static boolean collides(Vec3 p){
        var b=box(p);
        for(var entry:cells().entrySet()){var at=entry.getKey();if(!entry.getValue().equals("water")&&b.intersects(new Aabb(at.x(),at.y(),at.z(),at.x()+1.,at.y()+1.,at.z()+1.)))return true;}
        return false;
    }
    private static int nearest(Vec3 p){
        var at=block(new Vec3(p.x(),(p.y()+p.y()+.5)/2,p.z()));double x=p.x()-at.x(), y=(p.y()+p.y()+.5)/2-at.y(),z=p.z()-at.z();
        double[] dist={z,1-z,x,1-x,1-y};int result=4;double best=Double.MAX_VALUE;
        for(int d=0;d<5;d++)if(!cells().containsKey(side(at,d))&&dist[d]<best){best=dist[d];result=d;}
        return result;
    }
    private static LiveExperienceOrbs.View view(LiveItemEntities items,int n){return items.orbViews().stream().filter(v->v.uuid().equals(uuid(n))).findFirst().orElseThrow();}
    private static CompoundTag saved(ItemEntityAnvil store,int n)throws Exception{return store.read(COL).entities().stream().filter(r->uuid(n).equals(LiveItemEntities.uuid(r.children().get("UUID")))).findFirst().orElseThrow();}
    // Independent scalar full-cube version of native collide_with: Y,
    // larger horizontal first (X on ties); overlapping single cube has
    // no further inner grid cell and contributes no clipping plane.
    private static double clip(Aabb b,int axis,double d){
        if(d==0)return 0;int p=(axis+1)%3,q=(axis+2)%3;
        for(var entry:cells().entrySet()){
            if(entry.getValue().equals("water"))continue;
            var at=entry.getKey();var o=new Aabb(at.x(),at.y(),at.z(),at.x()+1.,at.y()+1.,at.z()+1.);
            if(o.lo(p)>b.hi(p)-1e-7||o.hi(p)<=b.lo(p)+1e-7||o.lo(q)>b.hi(q)-1e-7||o.hi(q)<=b.lo(q)+1e-7)continue;
            double gap=d>0?o.lo(axis)-b.hi(axis):o.hi(axis)-b.lo(axis);
            if(d>0&&gap>=-1e-7&&gap<d||d<0&&gap<=1e-7&&gap>d)d=gap;
            if(Math.abs(d)<1e-7)return 0;
        }
        return d;
    }
    private static Vec3 resolve(Vec3 at,Vec3 ask){
        var b=box(at);double y=clip(b,1,ask.y());b=b.move(0,y,0);double x,z;
        if(Math.abs(ask.x())<Math.abs(ask.z())){z=clip(b,2,ask.z());x=clip(b.move(0,0,z),0,ask.x());}
        else{x=clip(b,0,ask.x());z=clip(b.move(x,0,0),2,ask.z());}
        return new Vec3(x,y,z);
    }
    private static final class Model {
        Vec3 at,v;final java.util.Random random;final int id;int draws;boolean retired,ground,clipped;double fall;
        final Case c;
        Model(Case c,Vec3 at,Vec3 v,double fall,int id){this.c=c;this.at=at;this.v=v;this.fall=fall;this.id=id;random=new java.util.Random(mix(stream(id)));random.nextLong();random.nextLong();}
        void turn(){int dir=nearest(at);float speed=random.nextFloat()*.2F+.1F;draws++;
            // Native orb suppresses gravity while the entry body collides.
            double vx=v.x()*.75,vy=v.y()*.75,vz=v.z()*.75;
            var wanted=switch(dir){case 0->new Vec3(vx,vy,-speed);case 1->new Vec3(vx,vy,speed);case 2->new Vec3(-speed,vy,vz);case 3->new Vec3(speed,vy,vz);default->new Vec3(vx,speed,vz);};
            var moved=resolve(at,wanted);
            boolean vertical=wanted.y()!=moved.y();ground=vertical&&wanted.y()<0;
            clipped=!wanted.equals(moved);
            var old=at;
            double got=moved.x()*moved.x()+moved.y()*moved.y()+moved.z()*moved.z(),ask=wanted.x()*wanted.x()+wanted.y()*wanted.y()+wanted.z()*wanted.z();
            if(got>1e-7||ask-got<1e-7)at=new Vec3(at.x()+moved.x(),at.y()+moved.y(),at.z()+moved.z());
            fall=ground?0:at.y()<old.y()?fall-(at.y()-old.y()):fall;
            float drag=ground?.98F*.6F:.98F;
            double y=vertical?(0.0-wanted.y())*1.0*0.0:wanted.y();
            if(ground&&wanted.y()<-(c.gravity?.03:0))y=-wanted.y()*.4;
            else y*=drag;
            v=new Vec3((Math.abs(wanted.x()-moved.x())>=1e-5F?-wanted.x()*0:wanted.x())*drag,y,
                    (Math.abs(wanted.z()-moved.z())>=1e-5F?-wanted.z()*0:wanted.z())*drag);
        }
        boolean eligible(){return !ground&&collides(at)&&collides(new Vec3(at.x()+v.x(),at.y()+v.y(),at.z()+v.z()));}
        void verifyRandom(WorldgenRandom.Legacy.State actual){
            var witness=new java.util.Random(mix(stream(id)));witness.nextLong();witness.nextLong();
            for(int i=0;i<draws;i++)witness.nextFloat();eq(WorldgenRandom.Legacy.fromState(actual).nextLong(),witness.nextLong(),"independent source continuation");
        }
    }
    public static void exercise(PreparedCohortService.TicketedWorld owner,SavedWorldStart save)throws Exception{
        var items=owner.liveItems(DIM).orElseThrow();int exact=0,cold=0,clipped=0;
        try(var hold=StockProductionConstructorFixture.hold(owner,DIM,COL)){
            owner.handedMillis(NOW);items.activate(COL);
            var models=new ArrayList<Model>();
            for(int n=1;n<=CASES.size();n++){
                var c=CASES.get(n-1);var actual=view(items,n);eq(actual.entity(),n,"physical source allocation");
                boolean selected=c.canonical;
                eq(items.bodyRandomState(uuid(n)),selected?Optional.of(body(n).snapshot()):Optional.empty(),"constructor post-UUID receipt "+n);
                eq(Float.floatToRawIntBits(actual.yaw()),Float.floatToRawIntBits(17F),"saved yaw overlay");
                if(n<=6)models.add(new Model(c,actual.position(),actual.velocity(),2,n));
            }
            eq(save.stockConstructorSeeds().snapshot().next(),stream(CASES.size()),"once per root");
            for(int t=1;t<=2;t++){
                items.tick(List.of(COL),owner.gameTime()+t,2);items.flush(t+1,()->{});
                for(int n=1;n<=6;n++){
                    var m=models.get(n-1);if(m.retired)continue;
                    if(!m.eligible()){m.retired=true;eq(items.bodyRandomState(uuid(n)),Optional.empty(),"clear start/endpoint or ground retires private stream");continue;}
                    m.turn();var actual=view(items,n);eq(actual.position(),m.at,"native dry orb resolved position "+n+" turn "+t);
                    eq(actual.velocity(),m.v,"native dry drag "+n+" turn "+t);eq(actual.ground(),m.ground,"ordinary body collision ground");if(m.clipped)clipped++;
                    m.verifyRandom(items.bodyRandomState(uuid(n)).orElseThrow());
                    var row=saved(save.stockEntityStorage(DIM),n);eq(row.children().get("Pos"),vec(m.at),"physical move");
                    eq(row.children().get("Motion"),vec(m.v),"physical motion");eq(row.children().get("Age"),new ShortTag((short)(10+t)),"native age");
                    eq(row.children().get("fall_distance"),new DoubleTag(m.fall),"native rounded actual fall");
                    exact++;
                }
                eq(items.bodyRandomState(uuid(7)),Optional.empty(),"nearby water retires private stream; no hazard RNG guessed");
                eq(items.bodyRandomState(uuid(8)),Optional.empty(),"noncanonical saved state remains legacy");
                eq(items.bodyRandomState(uuid(9)),Optional.empty(),"start colliding but moved box clear: no escape draw");
                if(t==1){var p=at(CASES.get(8));eq(view(items,9).position(),new Vec3(p.x()+.3,p.y(),p.z()),"clear requested endpoint preserves ordinary motion and suppresses gravity");}
                eq(save.stockConstructorSeeds().snapshot().next(),stream(CASES.size()),"ticks reserve no more constructor draws");
            }
            items.unload(COL);items.activate(COL);
            // A true cold body uses a new native constructor seed. Only a still
            // colliding, canonical saved root can earn another private stream.
            var coldModels=new LinkedHashMap<Integer,Model>();
            for(int n=1;n<=6;n++){
                var actual=view(items,n);eq(actual.entity(),CASES.size()+n,"cold entity identity");
                var row=saved(save.stockEntityStorage(DIM),n);var raw=(ListTag)row.children().get("Motion");
                boolean signedZero=raw.elements().stream().anyMatch(v->Double.doubleToRawLongBits(((DoubleTag)v).value())==Long.MIN_VALUE);
                // The bounded constructor codec explicitly excludes signed
                // zero, including the clipped upward velocity produced by
                // the all-blocked real prior body. Do not fabricate a cold
                // receipt for that still-unsupported numeric saved root.
                var expected=signedZero?Optional.<WorldgenRandom.Legacy.State>empty():Optional.of(body(actual.entity()).snapshot());
                eq(items.bodyRandomState(uuid(n)),expected,"cold constructor receipt "+n);
                double fall=((DoubleTag)row.children().get("fall_distance")).value();
                var m=new Model(CASES.get(n-1),actual.position(),actual.velocity(),fall,actual.entity());m.ground=actual.ground();
                if(expected.isPresent()&&m.eligible()){cold++;coldModels.put(n,m);}
            }
            eq(save.stockConstructorSeeds().snapshot().next(),stream(2*CASES.size()),"cold exact allocation count");
            items.tick(List.of(COL),owner.gameTime()+3,2);items.flush(4,()->{});
            for(var entry:coldModels.entrySet()){
                var m=entry.getValue();m.turn();var actual=view(items,entry.getKey());
                eq(actual.position(),m.at,"cold actual native escape using renewed constructor");eq(actual.velocity(),m.v,"cold actual drag");
                m.verifyRandom(items.bodyRandomState(uuid(entry.getKey())).orElseThrow());
                eq(saved(save.stockEntityStorage(DIM),entry.getKey()).children().get("Age"),new ShortTag((short)13),"cold physical age");exact++;
            }
            if(exact<11||cold<1||clipped<1)throw new AssertionError("insufficient physical escape/cold coverage "+exact+"/"+cold);
            items.prepareExperience(new Vec3(COL.x()*16+2.5,75,COL.z()*16+2.5),1).run();
            var created=items.orbViews().stream().filter(v->v.entity()==2*CASES.size()+1).findFirst().orElseThrow();
            eq(items.bodyRandomState(created.uuid()),Optional.empty(),"fresh award remains legacy");
        }
        System.out.println("actual factory stock saved orb: "+exact+" exact dry escape turns, "+clipped+" clipped, "+cold+" physical cold collision receipts, hazard/noncanonical/clear endpoint refusals, no seeded fresh awards");
    }
    public static void legacy(PreparedCohortService.TicketedWorld owner,SavedWorldStart save)throws Exception{
        try(var hold=StockProductionConstructorFixture.hold(owner,DIM,COL)){
            var items=owner.liveItems(DIM).orElseThrow();items.activate(COL);
            for(int n=1;n<=CASES.size();n++)eq(items.bodyRandomState(uuid(n)),Optional.empty(),"recorded constructor mode disabled");
            eq(save.stockConstructorSeeds().snapshot().next(),0L,"recording consumes no shared resident seed");
        }
    }
}
