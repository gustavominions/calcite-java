package calcite.world;

import calcite.world.FeatureRegion.Pos;
import calcite.world.GeneratedBlockEntityOrder.RealPositions;
import calcite.world.GeneratedBlockEntityOrder.PendingPositions;
import calcite.wire.NbtCodec.*;
import java.nio.file.Path;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;

/** Actual native OpenHashMap + JavaHashMap/Set order through insertion, deletion,
 * resize/shrink, same-position realization, mixed and treeified position collisions. */
public final class GeneratedBlockEntityOrderTest {
    private static final long SEED=42;
    private static final int CX=-46,CZ=28;
    private static Pos pos(int i){return new Pos(-736+i%16,40+i/16,448+(i*7)%16);}
    private static Pos collided(int i){return new Pos(-730,300-i*31,448+i);}
    private static final int[] SCRAMBLE={6,1,9,0,11,5,2,4,10,7,3,8};
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    private static String row(String label,List<Pos> positions){
        return label+"="+String.join(";",positions.stream().map(p->p.x()+","+p.y()+","+p.z()).toList())+"\n";
    }
    private static String sha(String s)throws Exception{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
            .digest(s.getBytes(StandardCharsets.UTF_8)));}
    private static void row(StringBuilder records,String label,RealPositions real,PendingPositions pending){
        records.append(row(label+":proto",real.order()));
        records.append(row(label+":save",GeneratedBlockEntityOrder.save(real,pending,new HashSet<>(real.order()))));
    }
    private static void tableWitness()throws Exception{
        var records=new StringBuilder();var real=new RealPositions();var pending=new PendingPositions();
        for(int i=0;i<96;i++)real.put(pos(i));row(records,"grow",real,pending);
        for(int i=0;i<83;i++)real.remove(pos(i));row(records,"shrink",real,pending);
        for(int i=0;i<13;i++)real.put(pos(i*3));real.put(pos(0));row(records,"reinsert",real,pending);
        for(int i=100;i<148;i++)pending.put(pos(i));
        for(int i=100;i<118;i++)pending.remove(pos(i));
        for(int i=103;i<112;i++){pending.remove(pos(i));real.put(pos(i));}row(records,"mixed",real,pending);
        var collision=new RealPositions();var wait=new PendingPositions();
        for(int i=0;i<12;i++)collision.put(collided(i));row(records,"real_collision",collision,wait);
        for(int i=0;i<12;i++)wait.put(collided(i));row(records,"pending_collision",new RealPositions(),wait);
        for(int i=0;i<3;i++)wait.remove(collided(i));row(records,"pending_remove",new RealPositions(),wait);
        var mixed=new RealPositions();var half=new PendingPositions();
        for(int i=0;i<SCRAMBLE.length;i++)if((i&1)==0)mixed.put(collided(SCRAMBLE[i]));else half.put(collided(SCRAMBLE[i]));
        row(records,"mixed_collision",mixed,half);
        for(int i=0;i<SCRAMBLE.length;i++){
            var p=collided(SCRAMBLE[i]);mixed.remove(p);half.remove(p);
            if(i%3==0)half.put(p);else mixed.put(p);
        }
        row(records,"transfer_collision",mixed,half);
        check(records.toString().lines().count()==18,"native row count");
        // Direct sealed native Calx order transcript, same operations.
        check(sha(records.toString()).equals("1cb87cf71eb545e6a7c26d237997db49737faf4d987ebb8427bd71462771dc9e"),"native table/order hash "+sha(records.toString()));
        System.out.println("18/18 native exact proto/set order rows, grow/shrink/collisions and mixed transfer");
    }
    private static final class Fixture {
        final FeatureRegion region;final FeatureRegion.Chunk center;
        final int chest=SurfaceAssets.state("minecraft:chest"),sculk=SurfaceAssets.state("minecraft:sculk_catalyst");
        Fixture(FeatureFacts facts){
            var level=new NoiseTerrain.Level(-64,384);
            var base=new NoiseTerrain.Chunk(level,new int[level.height()*256],new int[256],new int[256],
                    java.util.Collections.nCopies(level.height()/16,List.of()));
            var chunks=new ArrayList<FeatureRegion.Chunk>();for(int i=0;i<9;i++)chunks.add(new FeatureRegion.Chunk(base));
            center=chunks.get(4);region=new FeatureRegion(CX,CZ,facts,chunks,SEED,null,null,63,384);
        }
        void real(Pos p,long seed){
            check(region.set(p,chest,2),"real chest placement");
            check(region.blockEntity(p,"minecraft:chest"),"chest marker lookup");
            region.lootChest(p,"minecraft:chests/shipwreck_treasure",seed);
        }
        void pending(Pos p){check(region.set(p,sculk,2),"pending sculk placement");}
        void remove(Pos p){check(region.set(p,FeatureRegion.AIR,2),"remove placement");}
        void record(StringBuilder results,String label){
            var tags=FeatureRegion.blockEntityTags(center);
            var positions=new ArrayList<Pos>();
            for(var tag:tags){
                var t=tag.children();var p=new Pos(((IntTag)t.get("x")).value(),((IntTag)t.get("y")).value(),((IntTag)t.get("z")).value());
                positions.add(p);
                if(new StringTag("DUMMY").equals(t.get("id")))
                    check(new ByteTag((byte)1).equals(t.get("keepPacked"))&&region.state(p)==sculk,"pending marker preserved");
                else {
                    check(new StringTag("minecraft:chest").equals(t.get("id"))&&new ByteTag((byte)0).equals(t.get("keepPacked"))
                            &&region.state(p)==chest&&t.get("LootTableSeed") instanceof LongTag,"real tag preserved");
                }
            }
            check(new HashSet<>(positions).size()==positions.size(),"duplicate saved position");
            check(tags.equals(FeatureRegion.blockEntityTags(center)),"reading saved order must not mutate map");
            results.append(row(label+":save",positions));
        }
    }
    private static void ownerWitness(FeatureFacts facts)throws Exception{
        var records=new StringBuilder();var f=new Fixture(facts);
        for(int i=0;i<96;i++)f.real(pos(i),i+10L);f.record(records,"grow");
        for(int i=0;i<83;i++)f.remove(pos(i));f.record(records,"shrink");
        for(int i=0;i<13;i++)f.real(pos(i*3),i+10L);f.real(pos(0),133L);f.record(records,"reinsert");
        for(int i=100;i<148;i++)f.pending(pos(i));
        for(int i=100;i<118;i++)f.remove(pos(i));
        for(int i=103;i<112;i++){f.remove(pos(i));f.real(pos(i),i+10L);}f.record(records,"mixed");
        var realCollision=new Fixture(facts);
        for(int i=0;i<12;i++)realCollision.real(collided(i),i+1L);
        realCollision.record(records,"real_collision");
        var pendCollision=new Fixture(facts);
        for(int i=0;i<12;i++)pendCollision.pending(collided(i));pendCollision.record(records,"pending_collision");
        for(int i=0;i<3;i++)pendCollision.remove(collided(i));pendCollision.record(records,"pending_remove");
        var mixed=new Fixture(facts);
        for(int i=0;i<SCRAMBLE.length;i++)if((i&1)==0)mixed.real(collided(SCRAMBLE[i]),i+1L);else mixed.pending(collided(SCRAMBLE[i]));
        mixed.record(records,"mixed_collision");
        for(int i=0;i<SCRAMBLE.length;i++){
            var p=collided(SCRAMBLE[i]);mixed.remove(p);
            if(i%3==0)mixed.pending(p);else mixed.real(p,i+1L);
        }
        mixed.record(records,"transfer_collision");
        check(sha(records.toString()).equals("24cea64b3538a762d53fb7db4f0002de3f4d49e469a2a20d9eff86b4bc1e1d75"),"actual owner native saved order hash "+sha(records.toString()));
        System.out.println("9/9 actual FeatureRegion native save-order rows, repeated read/realization/remove/reinsert, real/pending tags and seeds");
    }
    public static void main(String[] args)throws Exception{
        tableWitness();
        String input=System.getenv("CALCITE_TEST_FEATURE_FACTS");
        if(input==null){System.out.println("actual owner test skipped; explicit stock features required");System.out.println("ok");return;}
        ownerWitness(FeatureFacts.open(Path.of(input)));
    }
}
