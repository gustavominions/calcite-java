package calcite.runtime;

import calcite.wire.PlayJoinPackets.GameMode;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import calcite.world.BlockPos;
import calcite.world.ChunkPos;
import java.io.IOException;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

import static calcite.runtime.PlayerPlacement.*;
import static calcite.runtime.SavedPlayerPosition.Position;
import static calcite.runtime.SavedPlayerPosition.Rotation;

public final class PlayerPlacementTest {
    private static final UUID PLAYER = UUID.fromString("069a79f4-44e9-4726-a5be-fca90e38aaf5");
    private static final String OVERWORLD = "minecraft:overworld", NETHER = "minecraft:the_nether";
    private static void eq(Object actual, Object expected) { if (!Objects.equals(actual,expected)) throw new AssertionError(actual + " != " + expected); }
    private static void check(boolean ok) { if (!ok) throw new AssertionError(); }
    private static void illegal(Runnable action) { try { action.run(); throw new AssertionError("expected illegal transition"); } catch (IllegalStateException expected) {} }
    private static CompoundTag data(Map<String,Tag> values) { return new CompoundTag(values); }
    private static ListTag numbers(double... values) {
        var a=new ArrayList<Tag>(); for(double v:values)a.add(new DoubleTag(v)); return new ListTag(6,a);
    }
    static final class Fixture implements LevelAccess {
        final ArrayList<String> actions=new ArrayList<>();
        Spawn spawn=new Spawn(OVERWORLD,new BlockPos(0,64,0),new Rotation(120,-18));
        List<String> dimensions=List.of(OVERWORLD,NETHER);
        boolean pending, full, entities, loading=true, safe;
        int fixedY = 73;
        public List<String> dimensions(){return dimensions;}
        public Spawn worldSpawn(){return spawn;}
        public boolean worldSpawnPending(){return pending;}
        public double distanceToBorder(String dim,int x,int z){return 2_999_984;}
        public void requestSearchChunk(String dim,ChunkPos c){actions.add("search "+dim+" "+c.x()+" "+c.z());}
        public boolean full(String dim,ChunkPos c){return full;}
        public void touchSearchChunk(String dim,ChunkPos c){actions.add("touch "+c.x()+" "+c.z());}
        public OptionalInt safeColumnY(String dim,int x,int z){actions.add("column "+x+" "+z);return safe?OptionalInt.of(61):OptionalInt.empty();}
        public int fixupHeight(String dim,BlockPos b){actions.add("fix "+dim+" "+b.y());return fixedY;}
        public void requestSpawnArea(String dim,ChunkPos c,int r){actions.add("load "+dim+" "+c.x()+" "+c.z()+" r"+r);}
        public int loadingLevel(String dim,ChunkPos c){return loading?FULL_LEVEL:FULL_LEVEL+1;}
        public void updateEntities(String dim,ChunkPos c,int r){actions.add("entities "+r);}
        public boolean entitiesLoaded(String dim,ChunkPos c){return entities;}
        public void keepSpawnArea(String dim,ChunkPos c,int r){actions.add("keep "+r);}
    }
    // Values/errors cross-checked against pinned src/test/players.calx::saved_places.
    static void savedFields() throws IOException {
        var input=data(Map.of("Dimension",new StringTag(NETHER),
                "Pos",numbers(1.5,2,-3),"Rotation",new ListTag(5,List.of(new FloatTag(90),new FloatTag(10)))));
        var named=NbtCodec.readNamed(NbtCodec.writeNamed(new Named("",input)),NbtCodec.DEFAULT_LIMITS);
        var fine=SavedPlayerPosition.read((CompoundTag)named.tag());
        eq(fine.dimension().orElseThrow(),NETHER);eq(fine.position().orElseThrow(),new Position(1.5,2,-3));
        eq(fine.rotation().orElseThrow(),new Rotation(90,10));check(fine.diagnostic().isEmpty());

        var partial=SavedPlayerPosition.read(data(Map.of("Dimension",new IntTag(5),"Pos",numbers(1,2,3,4),"Rotation",new StringTag("up"))));
        eq(partial.position().orElseThrow(),new Position(1,2,3)); check(partial.rotation().isEmpty()); check(partial.dimension().isEmpty());
        eq(partial.diagnostic().orElseThrow(),"Not a list: \"up\"; Input is not a list of 3 elements; Not a string");

        var broken=SavedPlayerPosition.read(data(Map.of("Dimension",new StringTag("Bad:place"),"Rotation",new IntArrayTag(new int[]{1}))));
        eq(broken.diagnostic().orElseThrow(),"Input is not a list of 2 elements; Not a valid resource location: Bad:place Non [a-z0-9_.-] character in namespace of identifier: Bad:place");
        eq(SavedPlayerPosition.read(data(Map.of("Dimension",new StringTag("the_nether"),"Pos",new LongArrayTag(new long[]{1,-2,3})))).dimension().orElseThrow(),NETHER);
        eq(new Rotation(1234,-460).snapped(),new Rotation(1234,-90));
        eq(new Rotation(Float.NaN,Float.POSITIVE_INFINITY).snapped(),new Rotation(0,0));
    }
    // Check the same walk/radius vectors and each candidate's index from pinned src/test/spawn.calx::walks.
    static void sourceWalk() {
        int[] counts={1,9,441,1024,1024};
        int[] radii={0,1,10,16,Integer.MAX_VALUE};
        for(int i=0;i<radii.length;i++)eq(candidateCount(radii[i]),counts[i]);
        eq(searchRadius(10,5.5),5);eq(searchRadius(-5,99),0);eq(searchRadius(0,1),1);eq(searchRadius(10,-3),1);
        var origin=new BlockPos(0,60,0);
        for(int[] pair:new int[][]{{0,0},{1,0},{1,8},{3,20},{10,0},{10,440},{20,1000}}) {
            var w=new Walk(origin,pair[0],pair[1]);int side=2*pair[0]+1;var seen=new TreeSet<Integer>();
            for(int i=0;i<w.count();i++){
                var c=w.next();check(!c.fallback());int value=(c.z()+pair[0])*side+c.x()+pair[0];
                int stride=w.count()<=16?w.count()-1:17;
                eq(value,(pair[1]+stride*i)%w.count());check(seen.add(value));
            }
            eq(w.next(),new Candidate(0,0,true));eq(w.next(),new Candidate(0,0,true));
        }
    }
    static void savedJoin() throws Exception {
        var world = new Fixture();world.spawn=new Spawn(NETHER,new BlockPos(70,90,80),new Rotation(15,24));world.pending=true;
        var first=data(Map.of("Dimension",new StringTag("other:removed"),"Pos",numbers(-16.2,30,-.1),
                "Rotation",numbers(777,-460),"playerGameType",new IntTag(1),"previousPlayerGameType",new IntTag(3),
                "SelectedItemSlot",new ByteTag((byte)8),"abilities",data(Map.of("flying",new ByteTag((byte)1),"flySpeed",new FloatTag(.125f)))));
        var calls=new AtomicInteger();
        var join=begin(PLAYER,new Settings(GameMode.SURVIVAL,false,10),world,id->{
            eq(id,PLAYER); if(calls.getAndIncrement()==0)return first; throw new IOException("changed after first read");
        },()->{ throw new AssertionError("saved position should not consume a random seed"); });
        eq(join.state(),State.WAIT_CHUNKS);eq(join.tick(),State.WAIT_CHUNKS);eq(world.actions,List.of("load "+NETHER+" -2 -1 r3"));
        illegal(()->join.commit(()->200));eq(calls.get(),1);
        world.full=true;eq(join.tick(),State.WAIT_CHUNKS);check(!world.actions.contains("keep 3"));
        world.entities=true;eq(join.tick(),State.READY);eq(join.tick(),State.READY);
        eq(world.actions,List.of("load "+NETHER+" -2 -1 r3","entities 3","entities 3","keep 3","keep 3"));
        var p=join.commit(()->500);
        eq(calls.get(),2);eq(p.player(),PLAYER);eq(p.entityId(),500);eq(p.dimension(),NETHER);
        eq(p.position(),new Position(-16.2,30,-.1));eq(p.rotation(),new Rotation(777,-90));
        eq(p.mode(),GameMode.CREATIVE);eq(p.previousMode(),Optional.of(GameMode.SPECTATOR));eq(p.selectedSlot(),8);
        check(p.abilities().flying()&&p.abilities().instantBuild()&&p.mayBuild());eq(p.abilities().flyingSpeed(),.125f);
        eq(join.tick(),State.COMMITTED);illegal(()->join.commit(()->501));illegal(join::cancel);
    }
    // Upstream CAL-2619: each pass discards only the nonfinite component it was given.
    static void playerAngles()throws Exception{
        var world=new Fixture();world.full=world.entities=true;
        var seeds=new RegionCounters.Seeds(null,0);
        var logs=new ArrayList<String>();
        var logger=java.util.logging.Logger.getLogger(ResidentRotation.class.getName());
        var capture=new java.util.logging.Handler(){
            public void publish(java.util.logging.LogRecord record){logs.add(record.getMessage());}
            public void flush(){}
            public void close(){}
        };
        logger.addHandler(capture);
        try{
            float nan=Float.NaN,inf=Float.POSITIVE_INFINITY;
            float[][] pairs={{nan,nan,nan,nan},{-inf,30,-inf,30},{135,nan,135,nan},
                    {-135,200,-135,200},{nan,nan,755,420},{725,-90,10,70},{nan,inf,-inf,nan}};
            String[][] errors={{"NaN","NaN","NaN","NaN"},{"-Infinity","-Infinity"},{"NaN","NaN"},
                    {},{"NaN","NaN"},{},{"-Infinity","NaN","NaN","Infinity"}};
            var want=List.of(new Rotation(Float.intBitsToFloat(0x438e395a),0),new Rotation(Float.intBitsToFloat(0x43527dd4),30),
                    new Rotation(135,0),new Rotation(-135,90),new Rotation(35,60),new Rotation(725,-90),
                    new Rotation(Float.intBitsToFloat(0x42a13549),0));
            for(int i=0;i<pairs.length;i++){
                float[] pair=pairs[i];
                var reads=new AtomicInteger();
                var placement=begin(PLAYER,new Settings(GameMode.SURVIVAL,false,0),world,id->{
                    int k=2*reads.getAndIncrement();
                    return data(Map.of("Pos",numbers(0,64,0),"Rotation",numbers(pair[k],pair[k+1])));
                },()->{throw new AssertionError("player constructor consumed spawn search randomness");},seeds);
                eq(placement.tick(),State.READY);
                logs.clear();
                eq(placement.commit(()->700,OptionalInt.empty(),12345L+i*50).rotation(),want.get(i));
                eq(logs,Arrays.stream(errors[i]).map(v->"Invalid entity rotation: "+v+", discarding.").toList());
                eq(reads.get(),2);
            }
        }finally{logger.removeHandler(capture);}
    }

    static void readinessAndMode() throws Exception {
        var world=new Fixture();world.pending=true;
        var prepared=begin(PLAYER,new Settings(GameMode.SURVIVAL,false,0),world,id->null,()->5);
        eq(prepared.tick(),State.WAIT_WORLD_SPAWN);check(world.actions.isEmpty());
        world.pending=false;eq(prepared.tick(),State.SEARCH);eq(world.actions,List.of("search "+OVERWORLD+" 0 0"));
        world.full=true;eq(prepared.tick(),State.WAIT_CHUNKS);
        eq(world.actions,List.of("search "+OVERWORLD+" 0 0","touch 0 0","column 0 0","search "+OVERWORLD+" 0 0",
                "fix "+OVERWORLD+" 64","load "+OVERWORLD+" 0 0 r3","entities 3"));
        // A pending FULL request may fall away as the PlayerSpawn ticket expires. No full
        // chunks means no entity load awaits; unready but no-longer-required chunks don't block.
        world.full=false;world.loading=false;eq(prepared.tick(),State.READY);
        eq(prepared.commit(()->10,OptionalInt.of(17)).position(),new Position(.5,73,.5));
        var fresh=new Fixture();fresh.spawn=new Spawn("missing:spawn",new BlockPos(-3,128,4),new Rotation(45,23));
        fresh.full=fresh.entities=true;
        var spectator=begin(PLAYER,new Settings(GameMode.SPECTATOR,true,0),fresh,
                id->data(Map.of("playerGameType",new IntTag(1),"SelectedItemSlot",new IntTag(22))),
                ()->{ throw new AssertionError("spectator must not search"); });
        eq(spectator.tick(),State.READY);
        var p=spectator.commit(()->1);
        eq(p.dimension(),OVERWORLD);eq(p.position(),new Position(-2.5,128,4.5));eq(p.mode(),GameMode.SPECTATOR);
        eq(p.selectedSlot(),0);check(!p.mayBuild());check(p.abilities().flying());
        check(fresh.actions.stream().noneMatch(s->s.startsWith("fix")||s.startsWith("search")));
        var adventure=begin(PLAYER,new Settings(GameMode.ADVENTURE,false,0),fresh,id->null,()->{throw new AssertionError();});
        eq(adventure.tick(),State.READY);eq(adventure.commit(()->12).position().y(),73.0);
        var cancel=begin(PLAYER,new Settings(GameMode.SPECTATOR,false,0),fresh,id->null,()->0);
        cancel.cancel();eq(cancel.tick(),State.CANCELLED);illegal(()->cancel.commit(()->1));
        try { begin(PLAYER,new Settings(GameMode.SURVIVAL,false,0),fresh,id->{throw new IOException("bad upgrade");},()->0);
              throw new AssertionError("must fail initial read"); }
        catch(IOException expected){ eq(expected.getMessage(),"bad upgrade"); }
    }
    public static void main(String[] args) throws Exception {
        savedFields();sourceWalk();savedJoin();playerAngles();readinessAndMode();
        System.out.println("Player spawn: pinned saved-position and search vectors, FULL/entity gate, expiry, second-read fallback and one-shot commit passed");
    }
}
