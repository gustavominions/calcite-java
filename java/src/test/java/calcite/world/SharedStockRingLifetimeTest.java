package calcite.world;

import calcite.wire.NbtCodec.*;
import calcite.test.StandaloneSkip;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.CompletionException;
import java.util.concurrent.atomic.AtomicBoolean;

/** Existing real stronghold request, semantic leaf and immutable
 * readiness lifetime. No synthetic ring positions are accepted. */
public final class SharedStockRingLifetimeTest {
    private static final ChunkPos NATIVE_ZERO=new ChunkPos(-25,-141),NATIVE_ONE=new ChunkPos(107,48);
    private static StructureAssets defs;
    private static ClimateBiomeSource climate;
    private static StockWorldGeneration generator;
    private static int controls;
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    private static void refuse(Runnable action){try{action.run();}catch(IllegalStateException|IllegalArgumentException expected){controls++;return;}throw new AssertionError("foreign ring operation admitted");}
    private static StockWorldGeneration generator(Path assets)throws Exception{
        var bundle=VerifiedVanillaBundle.open(assets.resolve("server-26.4.1.jar"));
        defs=StructureAssets.open(assets.resolve("structures.gz"),bundle);
        var structures=new StockWorldGeneration.Structures(defs,JigsawPools.openStock(bundle),StockStructureTemplates.open(bundle));
        String dim="minecraft:overworld";
        var source=new CompoundTag(Map.of("type",new StringTag("minecraft:multi_noise"),"preset",new StringTag(dim)));
        var gen=new CompoundTag(Map.of("type",new StringTag("minecraft:noise"),"settings",new StringTag(dim),"biome_source",source));
        var stem=new CompoundTag(Map.of("type",new StringTag(dim),"generator",gen));
        var config=new CompoundTag(Map.of("seed",new LongTag(42),"generate_structures",new ByteTag((byte)1),
                "dimensions",new CompoundTag(Map.of(dim,stem))));
        return StockWorldGeneration.open(config,dim,SurfaceAssets.open(assets.resolve("surface.json.gz")),
                CarverAssets.open(assets.resolve("carvers.json.gz")),assets.resolve("features.gz"),structures);
    }
    private static StructurePlacements.RingStages stage(){
        var owner=new StructurePlacements(defs,"minecraft:overworld",42,climate);
        var ring=owner.prepareStockRingStages();check(ring!=null,"stock ring missing");
        ring.claimScheduled();check(ring.shareable(),"canonical partial ring unavailable");return ring;
    }
    private static AtomicBoolean permit(){return new AtomicBoolean(true);}
    private static void empty(FreshStockRingDependencies pool){
        var s=pool.stats();check(s.leases()==0&&s.entries()==0&&s.references()==0&&s.inFlight()==0,"ring lease leaked "+s);
    }
    private static FreshStockRingDependencies.Receipt nativeResult(StructurePlacements.RingStages stage,int index){
        var r=stage.makeReceipt(index);check(r.resolved().equals(index==0?NATIVE_ZERO:NATIVE_ONE),"actual native ring result differs");
        return r;
    }
    public static void main(String[] args)throws Exception{
        var path=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(path==null){StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        generator=generator(Path.of(path));climate=ClimateBiomeSource.read(Map.of("type","minecraft:multi_noise","preset","minecraft:overworld"));
        var base=stage();var request=base.request(0);check(request.origin().equals(new ChunkPos(-20,-141)),"native ring origin");
        var pool=new FreshStockRingDependencies();
        // A solo issued stage may acquire a genuinely admitted consumer
        // while in flight, but never leaves a position cache afterward.
        var a=permit();var b=permit();
        var la=pool.admit(generator,a,List.of(request));var ca=la.next(request,base.leaf());check(ca.producer()&&ca.start(),"actual producer not issued");
        var follower=stage();var lb=pool.admit(generator,b,List.of(request));
        var cb=lb.next(request,follower.leaf());
        check(!cb.producer()&&cb.waiting()!=null&&!cb.waiting().isDone(),"matching consumer did not wait");
        var nativeZero=nativeResult(base,0);ca.made(nativeZero);
        check(cb.waiting()==null&&cb.receipt()==nativeZero,"immutable receipt absent");
        follower.useReceipt(0,cb.receipt());cb.used();
        check(follower.resolved(0).equals(NATIVE_ZERO)&&follower.leaf().equals(base.leaf()),"leaf/result changed");
        refuse(()->follower.useReceipt(0,nativeZero));refuse(()->stage().useReceipt(1,nativeZero));
        var completed=ca;refuse(()->completed.made(nativeZero));
        pool.release(a);pool.release(b);empty(pool);
        var late=permit();var lc=pool.admit(generator,late,List.of(request));
        check(lc.next(request,stage().leaf()).producer(),"late consumer used retired result");pool.release(late);empty(pool);
        // Unissued producer withdrawal releases its healthy waiter for
        // the same pending job, not a new scan or shared mutable cursor.
        a=permit();b=permit();la=pool.admit(generator,a,List.of(request));lb=pool.admit(generator,b,List.of(request));
        ca=la.next(request,stage().leaf());cb=lb.next(request,stage().leaf());var wait=cb.waiting();
        a.set(false);pool.release(a);check(wait.isDone()&&cb.receipt()==null&&!ca.start(),"unissued withdrawal did not release waiter");
        var next=lb.next(request,stage().leaf());check(next.producer()&&next.start(),"existing search not re-elected");
        next.made(nativeResult(stage(),0));pool.release(b);empty(pool);
        // Issued producer may finish only for still-admitted consumers.
        a=permit();b=permit();la=pool.admit(generator,a,List.of(request));lb=pool.admit(generator,b,List.of(request));
        ca=la.next(request,stage().leaf());cb=lb.next(request,stage().leaf());check(ca.start(),"issued withdrawal setup");
        a.set(false);pool.release(a);check(!cb.waiting().isDone(),"issued result discarded too soon");
        ca.made(nativeResult(stage(),0));check(cb.receipt().resolved().equals(NATIVE_ZERO),"healthy consumer lost result");cb.used();pool.release(b);empty(pool);
        // Waiting consumer release completes its own wait without
        // aborting the still-admitted producer's search.
        a=permit();b=permit();la=pool.admit(generator,a,List.of(request));lb=pool.admit(generator,b,List.of(request));
        ca=la.next(request,stage().leaf());cb=lb.next(request,stage().leaf());check(ca.start(),"waiting withdrawal setup");
        wait=cb.waiting();b.set(false);pool.release(b);check(wait.isDone(),"waiting consumer remained held");
        ca.made(nativeResult(stage(),0));pool.release(a);empty(pool);
        // Different incoming semantic leaf has to perform the original
        // local stage; matching position and ring seed are insufficient.
        var different=stage();nativeResult(different,1);check(!different.leaf().equals(stage().leaf()),"different leaf fixture missing");
        refuse(()->different.useReceipt(0,nativeZero));
        a=permit();b=permit();la=pool.admit(generator,a,List.of(request));lb=pool.admit(generator,b,List.of(request));
        ca=la.next(request,stage().leaf());check(lb.next(request,different.leaf())==null,"different leaf shared");different.advance(0);
        check(different.resolved(0).equals(NATIVE_ZERO),"independent different leaf ring changed");
        pool.release(a);pool.release(b);empty(pool);
        // A genuinely issued failure is terminal to its exact waiters.
        a=permit();b=permit();la=pool.admit(generator,a,List.of(request));lb=pool.admit(generator,b,List.of(request));
        ca=la.next(request,stage().leaf());cb=lb.next(request,stage().leaf());check(ca.start(),"fault setup");
        ca.failed(new IllegalStateException("injected ordinary ring calculation refusal"));
        boolean threw=false;try{cb.receipt();}catch(CompletionException expected){threw=true;}
        check(threw,"fault turned into a result");pool.release(a);pool.release(b);empty(pool);
        // Different actual source objects may never elect the same producer.
        var foreign=generator(Path.of(path));
        a=permit();b=permit();la=pool.admit(generator,a,List.of(request));lb=pool.admit(foreign,b,List.of(request));
        check(la.next(request,stage().leaf()).producer()&&lb.next(request,stage().leaf()).producer(),"foreign source reused");
        pool.release(a);pool.release(b);empty(pool);
        var s=pool.stats();
        check(s.reused()==2&&s.mismatched()==1&&s.withdrawn()==3&&s.faults()==1&&s.canceledBeforeIssue()>=1&&controls==4,"incomplete ring lifetime controls "+s+" controls "+controls);
        System.out.println("native ring 0/1 positions and leaf exact; issued/unissued and waiter withdrawals, fault, retired and foreign source, four refused receipts; "+s);
    }
}
