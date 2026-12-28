package calcite.runtime;

import calcite.game.LocalDifficulty;
import calcite.game.BlockPos;
import calcite.game.ChunkTickets.*;
import calcite.game.ScheduledBlockTicks;
import calcite.world.*;
import calcite.wire.NbtCodec.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;

public final class StockLocalDifficultyOwnerTest {
    static String scalar(){
        var out=new StringBuilder();
        for(var base:LocalDifficulty.Base.values())
            for(long total:new long[]{-9223372036854775807L,-1,0,71999,72000,72001,1511999,1512000,1512001,9223372036854775807L})
                for(long local:new long[]{-9223372036854775807L,-1,0,1,3599999,3600000,3600001,9223372036854775807L})
                    for(int phase=-1;phase<=8;phase++){
                        float moon=LocalDifficulty.moonBrightness(phase);var d=LocalDifficulty.at(base,total,local,moon);
                        out.append(base.ordinal()).append(':').append(total).append(':').append(local).append(':').append(phase).append(':')
                                .append(Integer.toUnsignedLong(Float.floatToRawIntBits(moon))).append(':')
                                .append(Integer.toUnsignedLong(Float.floatToRawIntBits(d.effective()))).append(':')
                                .append(Integer.toUnsignedLong(Float.floatToRawIntBits(d.special()))).append('\n');
                    }
        return out.toString();
    }
    private static void actual(EnvironmentOracle env,StockSpawnSettings settings)throws Exception{
        for(long t:new long[]{-192001,-1,0,23999,24000,47999,48000,71999,72000,95999,96000,119999,120000,
                143999,144000,167999,168000,191999,192000,Long.MIN_VALUE,Long.MAX_VALUE}){
            float expected=LocalDifficulty.moonBrightness((int)(Math.floorMod(t,192000L)/24000));
            assert Float.floatToRawIntBits(env.moonBrightness("minecraft:overworld",t))==Float.floatToRawIntBits(expected):t;
            assert Float.floatToRawIntBits(env.moonBrightness("minecraft:overworld_caves",t))==Float.floatToRawIntBits(expected):t;
            assert env.moonBrightness("minecraft:the_nether",t)==1F&&env.moonBrightness("minecraft:the_end",t)==1F:t;
        }
        String dim="minecraft:overworld";var root=Files.createTempDirectory("stock-local-difficulty");
        var a=new ChunkPos(0,0);var pos=new BlockPos(8,64,8);var missing=new BlockPos(1600,64,1600);
        try{
            SavedWorldStartTest.setUp(root);StockLocalBlockCommandOwnerTest.seed(root);var ticks=SavedChunkTicks.stockOwner();
            var spec=new TicketedStockWorld.Spec(dim,StockLocalBlockCommandOwnerTest.settings(root),ticks,
                    at->{throw new AssertionError("unexpected generation "+at);},w->new TicketedStockSimulation.Hooks(){
                        public void block(ScheduledBlockTicks.Owned t){}
                        public void fluid(ScheduledBlockTicks.Owned t){}
                        public void save(BlockPos.ChunkPos p,SavedChunkTicks.Queues q,long time){}
                    },2,2,true,1,1,()->false,t->{});
            try(var save=SavedWorldStart.open(root);var owner=new TicketedStockWorld.MultiDimension(save,List.of(spec))){
                owner.bindItems(save,new java.util.concurrent.atomic.AtomicInteger()::incrementAndGet);
                owner.spawnSettings(settings);owner.spawnSky(save,env,new StockWeatherCycle(save.stockWeatherStart(),Map.of(dim,new Random(123))),settings);
                var level=owner.level(dim);level.restoreTickets(List.of(new TicketSavedData.Restored(a,new Ticket(Type.FORCED,31))));
                // An actual demanded but not yet admitted FULL is a remembered no-load none.
                // The same cache survives until clearCache, including after physical admission.
                level.clearResidentReadSlots();owner.localDifficulty(dim,pos).orElseThrow();
                assert level.residentReadSlots().equals(List.of(a.pack()));
                for(int x=-2;x<=2;x++)for(int z=-2;z<=2;z++)StockLocalBlockCommandOwnerTest.load(level,new ChunkPos(x,z));
                level.promoteWaitingBodies();level.settleBetweenTicks();
                owner.localDifficulty(dim,pos).orElseThrow();
                assert level.residentReadSlots().equals(List.of(a.pack()));
                var follow=new NativeResidentChunkReads.Plan(k->level.fullResidencyOrder(ChunkPos.unpack(k)));
                follow.load(pos);assert level.acceptResidentReads(follow);
                assert level.residentReadSlots().equals(List.of(a.pack(),a.pack())); // native newer full, older none
                level.settleBetweenTicks();
                owner.changeClock("minecraft:overworld",false,1512000);owner.pluginClock(dim).orElseThrow().set(96000);
                assert owner.commandClock(dim,"minecraft:overworld",true).orElseThrow().totalTicks()==1512000;
                assert owner.commandClock(dim,"minecraft:overworld",false).orElseThrow().totalTicks()==96000;
                var base=LocalDifficulty.Base.HARD;var rng=new StockLevelRandom(1103);
                owner.simulation(dim).bindRandomTicks(()->0,rng);var before=rng.snapshot();
                level.clearResidentReadSlots();
                var east=new BlockPos(24,64,8);var b=new ChunkPos(1,0);
                var demand=Set.copyOf(level.fullDemand());
                assert owner.localDifficulty(dim,pos).orElseThrow().equals(LocalDifficulty.at(base,1512000,0,0));
                assert level.residentReadSlots().equals(List.of(a.pack()));
                assert owner.localDifficulty(dim,east).orElseThrow().equals(LocalDifficulty.at(base,1512000,0,0));
                assert level.residentReadSlots().equals(List.of(b.pack(),a.pack()));
                assert owner.localDifficulty(dim,pos).orElseThrow().equals(LocalDifficulty.at(base,1512000,0,0));
                assert level.residentReadSlots().equals(List.of(b.pack(),a.pack())); // native hit does not promote
                assert owner.localDifficulty(dim,missing).orElseThrow().equals(LocalDifficulty.at(base,1512000,0,0));
                var cut=level.inhabitCut(new TicketedStockLevel.SpawnCandidates(289,List.of(a)));cut.accept(a);cut.finish();
                assert level.inhabitedTime(a).orElseThrow()==1;
                assert owner.localDifficulty(dim,pos).orElseThrow().equals(LocalDifficulty.at(base,1512000,1,0));
                assert !owner.localDifficulty(dim,pos).orElseThrow().equals(owner.localDifficulty(dim,missing).orElseThrow());
                owner.pluginClock(dim).orElseThrow().set(0);
                assert owner.localDifficulty(dim,pos).orElseThrow().equals(LocalDifficulty.at(base,1512000,1,1));
                assert owner.localDifficulty(dim,missing).orElseThrow().equals(LocalDifficulty.at(base,1512000,0,0));
                assert rng.snapshot().equals(before);
                assert level.residentReadSlots().equals(List.of(new ChunkPos(100,100).pack(),b.pack(),a.pack())); // remembered none does not load
                level.settleBetweenTicks();assert Set.copyOf(level.fullDemand()).equals(demand);
                owner.checkpointChunks();
            }
            try(var f=AnvilRegionFile.openReadOnly(root.resolve("dimensions/minecraft/overworld/region"),0,0)){
                assert ((LongTag)ChunkNbtDocument.readFrom(f,a).orElseThrow().tag().children().get("InhabitedTime")).value()==1;
            }
        }finally{try(var walk=Files.walk(root)){for(var f:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}}
    }
    public static void main(String[] args)throws Exception{
        String scalars=scalar();
        if(args.length==1&&args[0].equals("--witness")){System.out.print(scalars);return;}
        String hash=HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(scalars.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        assert hash.equals("495ed02e23a56d35416c6f7e7b08d7424ea3e1f51ed589692cbe53c4f0ef4057"):hash;
        var bundle=System.getenv("CALCITE_TEST_JIGSAW_BUNDLE");if(bundle==null){calcite.test.StandaloneSkip.missing("stock server bundle");return;}
        actual(EnvironmentOracle.open(Path.of(bundle)),StockSpawnSettings.load(Path.of(bundle)));
        System.out.println("Stock local difficulty: 3200 native bit-exact rows, real global vs effective moon clocks and inhabited owner, unloaded fallback and preserved RNG");
    }
}
