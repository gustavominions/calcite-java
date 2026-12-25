package calcite.world;

import java.util.Map;
import java.util.SplittableRandom;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReferenceArray;

/** Exact last-leaf identity under shared profiles, collisions and concurrent independent owners. */
public final class SharedDepthProfileTest {
    private static final Map<String,String> PRESET=Map.of("type","minecraft:multi_noise","preset","minecraft:overworld");

    private static long lane(ClimateBiomeSource source,String setting,long seed,int lane) {
        var climate=new ClimateRouter(setting,seed);
        var scalar=source.resolver(climate);var reuse=source.resolver(climate);
        var raw=climate.context();var random=new SplittableRandom(42+lane);
        long checked=0;
        // Overlapping quart positions, different Y and history, negative coordinates,
        // coordinates separated by 128 which share the source memo slot, and distant
        // integer edges. All callers own independent contexts.
        for(int i=0;i<320;i++) {
            int x=(i%5==0?-130:i%5==1?-2:i%5==2?126:i%5==3?254:random.nextInt(-24,25));
            int z=(i%7==0?-129:i%7==1?-1:i%7==2?127:i%7==3?255:random.nextInt(-24,25));
            if(i%61==0){x=Integer.MIN_VALUE+i;z=Integer.MAX_VALUE-i;}
            for(int y=lane-16;y<80;y+=3) {
                if((checked&127)==0)reuse.restoreHistory(scalar.history());
                String expected=scalar.find(climate.atQuart(raw,x,y,z));
                if(!expected.equals(reuse.biomeAtQuart(x,y,z))||!scalar.history().equals(reuse.history()))
                    throw new AssertionError("profile changed winner or exact last leaf "+setting+"/"+seed+"/"+x+"/"+y+"/"+z);
                checked++;
            }
        }
        return checked;
    }

    // A deterministic synthetic tree guarantees ties inside one depth group
    // and across two groups. The actual stock tree and owner concurrency are
    // checked separately by lane() and the sealed stock-biome tests.
    private static void checkTiedProfiles() throws Exception {
        var nodeType=Class.forName("calcite.world.ClimateBiomeSource$Node");
        var arrayType=java.lang.reflect.Array.newInstance(nodeType,0).getClass();
        var makeNode=nodeType.getDeclaredConstructor(long[].class,long[].class,arrayType,String.class);
        makeNode.setAccessible(true);
        var indexType=Class.forName("calcite.world.ClimateBiomeSource$DepthIndex");
        var makeIndex=indexType.getDeclaredConstructor(nodeType);makeIndex.setAccessible(true);
        var profileType=Class.forName("calcite.world.ClimateBiomeSource$DepthColumn");
        var makeProfile=profileType.getDeclaredConstructor(int.class);makeProfile.setAccessible(true);
        var closestType=Class.forName("calcite.world.ClimateBiomeSource$Closest");
        var makeClosest=closestType.getDeclaredConstructor(nodeType,long.class);makeClosest.setAccessible(true);
        var fill=profileType.getDeclaredMethod("fill",indexType,long[].class,closestType);fill.setAccessible(true);
        var choose=profileType.getDeclaredMethod("choose",long[].class,nodeType);choose.setAccessible(true);
        var matches=profileType.getDeclaredMethod("matches",long[].class);matches.setAccessible(true);

        for(int axis:new int[]{0,4}){
            long[] loA={-10,-10,-10,-10,-10,-10,-10},hiA={11,11,11,11,11,11,11};
            long[] loB=loA.clone(),hiB=hiA.clone();
            loA[axis]=-1;hiA[axis]=0;loB[axis]=1;hiB[axis]=2;
            Object noChildren=java.lang.reflect.Array.newInstance(nodeType,0);
            var a=makeNode.newInstance(loA,hiA,noChildren,"minecraft:plains");
            var b=makeNode.newInstance(loB,hiB,noChildren,"minecraft:desert");
            Object kids=java.lang.reflect.Array.newInstance(nodeType,2);
            java.lang.reflect.Array.set(kids,0,a);java.lang.reflect.Array.set(kids,1,b);
            long[] loRoot=loA.clone(),hiRoot=hiB.clone();
            Object root=makeNode.newInstance(loRoot,hiRoot,kids,null);
            Object index=makeIndex.newInstance(root);
            Object profile=makeProfile.newInstance(axis==4?2:1);
            Object closest=makeClosest.newInstance(null,Long.MAX_VALUE);
            long[] target=new long[6];
            fill.invoke(profile,index,target,closest);
            if(choose.invoke(profile,target,a)!=a||choose.invoke(profile,target,b)!=b
                    ||choose.invoke(profile,target,null)!=a)
                throw new AssertionError("equal-score leaf history changed, axis "+axis);
            if(axis==4){
                target[4]=1;
                if(!((Boolean)matches.invoke(profile,(Object)target))||choose.invoke(profile,target,a)!=b)
                    throw new AssertionError("same horizontal profile changed depth selection");
            }
        }
        System.out.println("synthetic tied same-group and cross-depth-group profiles preserve separate last-leaf identities");
    }

    public static void main(String[] args) throws Exception {
        var source=ClimateBiomeSource.read(PRESET);
        var fields=ClimateBiomeSource.class.getDeclaredField("depthProfiles");fields.setAccessible(true);
        var climate=new ClimateRouter("minecraft:overworld",42L);
        var a=source.resolver(climate);
        a.biomeAtQuart(0,12,0);
        if(fields.get(source)!=null)throw new AssertionError("single resolver must not allocate shared profiles");
        var b=source.resolver(climate);
        var slots=(AtomicReferenceArray<?>)fields.get(source);
        if(slots.length()!=128*128)throw new AssertionError("invalid bounded profile table");
        int x=-13,z=18,slot=(x&127)|((z&127)*128);
        a.biomeAtQuart(x,10,z);
        Object profile=slots.get(slot);
        if(profile==null)throw new AssertionError("profile not published");
        b.biomeAtQuart(x,67,z);
        if(slots.get(slot)!=profile)throw new AssertionError("identical horizontal key rebuilt in another resolver");
        var raw=climate.context();
        var oracle=source.resolver(climate);
        oracle.find(climate.atQuart(raw,x,67,z));
        if(!oracle.history().equals(b.history()))throw new AssertionError("shared result differs from reference");
        // Slot collision: first owner must safely keep its already selected
        // immutable profile while new callers may observe the other one.
        b.biomeAtQuart(x+128,67,z+128);
        if(slots.get(slot)==profile)throw new AssertionError("fixture did not collide");
        a.biomeAtQuart(x,10,z);
        if(slots.get(slot)==profile)throw new AssertionError("resolver-local hit unnecessarily replaced shared entry");
        checkTiedProfiles();
        var pool=Executors.newFixedThreadPool(4);
        long count=0;
        try {
            var jobs=new java.util.ArrayList<Future<Long>>();
            for(int t=0;t<4;t++){
                final int lane=t;
                jobs.add(pool.submit(()->lane(source,lane==3?"minecraft:amplified":"minecraft:overworld",lane==0||lane==1?42L:lane,lane)));
            }
            for(var job:jobs)count+=job.get();
        } finally {pool.shutdown();}
        System.out.println(count+" exact shared-profile decisions and leaf identities across four independent concurrent owners");
    }
}
