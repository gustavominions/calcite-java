package calcite;

import calcite.game.Mining;
import calcite.game.PlayerCrafting.Ingredient;
import calcite.runtime.LiveBlockPublications;
import calcite.runtime.StockBlockLoot;
import calcite.runtime.TickRate;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.wire.NbtCodec.StringTag;
import calcite.world.VanillaWorldRegistries;
import calcite.world.VerifiedVanillaBundle;
import java.io.*;
import java.lang.reflect.*;
import java.nio.file.*;
import java.util.*;

/** Compare the actual factory's detached catalog owners, not a synthetic
 * parallel loop. The verified stock ZIP source witness remains independent. */
public final class StockParallelBootCatalogTest {
    private static final String THREAD="stock-boot-read-";
    private static long compared;
    public static void main(String[] args)throws Exception{
        String cfg=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(cfg==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        Path assets=Path.of(cfg),temp=Files.createTempDirectory("stock-parallel-boot");
        try{
            var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
            Path jar=assets.resolve("server-26.4.1.jar");
            var serial=VerifiedVanillaBundle.openIndexed(jar);
            var boot=VerifiedVanillaBundle.openForBoot(jar,temp.resolve("cache"));
            check(!serial.hasBootCapture()&&boot.hasBootCapture()&&StockBootCatalogs.workerCount(serial)==1,"detached versus held boot");
            int workers=StockBootCatalogs.workerCount(boot);
            // The actual production owner sees exactly the same verified
            // stock assets, with one cold held cache and detached serial.
            var a=factory(assets,registry,serial);var b=factory(assets,registry,boot);
            equivalent(a,b);
            check(noWorkers(),"stock boot worker escaped constructor");
            // A cold cache acquisition may become warm without reopening
            // the original path. Compare again, and never publish workers.
            var warm=VerifiedVanillaBundle.openForBoot(temp.resolve("absent.jar"),temp.resolve("cache"));
            var c=factory(assets,registry,warm);equivalent(a,c);
            check(noWorkers(),"stock warm worker escaped constructor");
            // Actual missing structure metadata returns the same exception;
            // no detached loader remains alive after this failure.
            Path bad=temp.resolve("bad");Files.createDirectory(bad);
            String before=failure(bad,registry,serial),after=failure(bad,registry,boot);
            check(before.equals(after)&&noWorkers(),"stock failure order/lifecycle");
            // Earlier registry refusal must win over the concurrently
            // missing structure asset, just as in the serial owner.
            var decode=PinnedVanillaRegistrySnapshot.class.getDeclaredMethod("decode",byte[].class,boolean.class);
            decode.setAccessible(true);
            var unverified=(PinnedVanillaRegistrySnapshot)decode.invoke(null,Files.readAllBytes(assets.resolve("registry-wire-779.bin")),false);
            String first=failure(bad,unverified,serial),second=failure(bad,unverified,boot);
            check(first.equals(second)&&first.contains("crafting requires the verified stock registry")&&noWorkers(),"earliest stock registry refusal");
            System.out.printf("stock boot (%d worker%s): cold/warm physical factories, all nine catalog owners, %,d exact data/rule comparisons, two ordered failures and all boot workers joined%n",
                    workers,workers==1?"":"s",compared);
        }finally{try(var paths=Files.walk(temp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
    private static OnlineWorldFactory factory(Path assets,PinnedVanillaRegistrySnapshot registry,VerifiedVanillaBundle bundle)throws IOException{
        return new OnlineWorldFactory(assets,registry,new LiveBlockPublications(),(d,e)->{},new TickRate()::runs,true,true,bundle);
    }
    private static String failure(Path bad,PinnedVanillaRegistrySnapshot registry,VerifiedVanillaBundle bundle)throws Exception{
        try{StockBootCatalogs.read(bad,bundle,registry,true);throw new AssertionError("missing structure asset accepted");}
        catch(IOException expected){return expected.getClass().getName()+": "+expected.getMessage();}
    }
    private static boolean noWorkers(){
        return Thread.getAllStackTraces().keySet().stream().noneMatch(t->t.isAlive()&&t.getName().startsWith(THREAD));
    }
    private static Object field(Object owner,String name)throws Exception{
        Field f=owner.getClass().getDeclaredField(name);f.setAccessible(true);return f.get(owner);
    }
    private static void fields(Object a,Object b,String... names)throws Exception{
        for(String name:names)same(field(a,name),field(b,name),name);
    }
    private static void equivalent(OnlineWorldFactory a,OnlineWorldFactory b)throws Exception{
        same(a.pluginLanguage(),b.pluginLanguage(),"language");fields(a,b,"stockPaintingGeometryMatchesWire");
        var ac=field(a,"crafting");var bc=field(b,"crafting");
        fields(ac,bc,"recipes","dynamic","unsupported");
        var as=field(ac,"stations");var bs=field(bc,"stations");
        fields(as,bs,"cuts","cooks","smiths","brews");
        var aa=field(a,"advancements");var ba=field(b,"advancements");
        fields(aa,ba,"definitions","itemTags","triggers","insertion","registryOrder","recipes");
        var al=(StockBlockLoot)field(a,"blockLoot");var bl=(StockBlockLoot)field(b,"blockLoot");
        fields(al,bl,"documents","predicates","rejected","itemTags","blockTags","enchantTags","sequenceNames","blockKeys","sheepShearing","slimeDeath");
        same(((Map<?,?>)field(al,"tables")).keySet(),((Map<?,?>)field(bl,"tables")).keySet(),"block loot tables");
        fields(field(al,"itemFunctions"),field(bl,"itemFunctions"),"maximumLevels","supported","enchantmentTags","smelting","stockRules","itemTags");
        var blocks=VanillaWorldRegistries.v26_4_1();
        for(String block:List.of("dirt","grass_block","stone","oak_log","oak_leaves","diamond_ore","coal_ore","sand","clay","gravel")){
            int state=blocks.blockStates().decode(new StringTag("minecraft:"+block));
            same(al.supports(state),bl.supports(state),"stock loot supports");same(al.tableName(state),bl.tableName(state),"stock loot table");
            if(al.supports(state))for(int seed=0;seed<8;seed++)
                same(al.drops(state,null,new Random(seed)),bl.drops(state,null,new Random(seed)),"loot RNG "+block);
        }
        fields(field(a,"spawnSettings"),field(b,"spawnSettings"),"biomes","categories","explicitGenerationProbability",
                "stockBiomeGenerationProbability","climates","dimensionLights","costs","structures");
        var ae=field(field(a,"spawnEnvironment"),"assets");var be=field(field(b,"spawnEnvironment"),"assets");
        fields(ae,be,"songs","paintings","dimensions","timelines","tags","clocks","commandNames","timeMarkers","clockTimelines");
        var am=(Map<?,?>)field(field(a,"miningTools"),"tools");var bm=(Map<?,?>)field(field(b,"miningTools"),"tools");
        check(am.keySet().equals(bm.keySet()),"mining tool IDs");
        for(var id:am.keySet()){
            var x=(Mining.Tool)am.get(id);var y=(Mining.Tool)bm.get(id);
            same(x.speed(),y.speed(),"tool speed");same(x.damagePerBlock(),y.damagePerBlock(),"tool damage");
            same(x.creativeDestruction(),y.creativeDestruction(),"tool creative");check(x.rules().size()==y.rules().size(),"tool rules");
            for(int i=0;i<x.rules().size();i++){
                var r=x.rules().get(i);var s=y.rules().get(i);same(r.speed(),s.speed(),"rule speed");same(r.correctForDrops(),s.correctForDrops(),"rule drops");
                for(int k=0;k<blocks.blockTypeCount();k++){check(r.matchesBlock().test(k)==s.matchesBlock().test(k),"tool membership");compared++;}
            }
        }
        var ag=(calcite.world.StockWorldGeneration.Structures)field(a,"structures");
        var bg=(calcite.world.StockWorldGeneration.Structures)field(b,"structures");
        fields(ag.assets(),bg.assets(),"classes","biomeTags","templateSizes","setTags","sets","order");
        fields(ag.pools(),bg.pools(),"pools","templates");
        fields(field(ag.templates(),"catalog"),field(bg.templates(),"catalog"),"raw","processors");
    }
    /** Compare actual records/holder sets and every captured raw template
     * byte; no parser-specific object identity is mistaken for a mismatch. */
    private static void same(Object a,Object b,String why)throws Exception{
        if(a==b){compared++;return;}
        check(a!=null&&b!=null,why);
        if(a instanceof Ingredient<?> x&&b instanceof Ingredient<?> y){
            if(x.accepts()==null||y.accepts()==null)check(x.accepts()==y.accepts(),why);
            else same(field(x.accepts(),"ids"),field(y.accepts(),"ids"),why+" ingredient holders");
            compared++;return;
        }
        if(a instanceof Map<?,?> x&&b instanceof Map<?,?> y){
            check(x.keySet().equals(y.keySet()),why+" keys");
            for(Object key:x.keySet())same(x.get(key),y.get(key),why);return;
        }
        if(a instanceof List<?> x&&b instanceof List<?> y){
            check(x.size()==y.size(),why+" list size");for(int i=0;i<x.size();i++)same(x.get(i),y.get(i),why);return;
        }
        if(a instanceof byte[] x&&b instanceof byte[] y){check(Arrays.equals(x,y),why+" raw bytes");compared+=x.length;return;}
        if(a.getClass().isArray()&&b.getClass().isArray()){
            int n=Array.getLength(a);check(n==Array.getLength(b),why+" array size");
            for(int i=0;i<n;i++)same(Array.get(a,i),Array.get(b,i),why);return;
        }
        if(a.getClass()==b.getClass()&&a.getClass().isRecord()&&a.getClass().getPackageName().startsWith("calcite.")){
            for(var c:a.getClass().getRecordComponents()){Method m=c.getAccessor();m.setAccessible(true);same(m.invoke(a),m.invoke(b),why+"/"+c.getName());}
            return;
        }
        check(a.equals(b),why+" values "+a.getClass().getName());compared++;
    }
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
}
