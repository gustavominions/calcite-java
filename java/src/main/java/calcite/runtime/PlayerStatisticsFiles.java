package calcite.runtime;

import calcite.wire.MinecraftProtocol;
import calcite.world.HistoricalPlayerProgress;
import calcite.data.JsonReader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import static calcite.runtime.PlayerProgressFiles.BYTES_LIMIT;
import static calcite.runtime.PlayerProgressFiles.directory;

/**
 * Current-version world players/stats/&lt;verified UUID&gt;.json boundary. Pass an owner-controlled
 * world directory and serialize the player's reconnect/save sequence. Missing statistics do not
 * create directories. No historical username migration, plugin registry changes or data fixing.
 */
public final class PlayerStatisticsFiles {
    private final Path world;
    private final Path players;
    private final Path stats;

    public PlayerStatisticsFiles(Path worldDirectory) throws IOException {
        world = Objects.requireNonNull(worldDirectory).toAbsolutePath().normalize();
        if (!directory(world)) throw new IOException("world folder does not exist");
        players = world.resolve("players");
        stats = players.resolve("stats");
    }

    /** Read only the requested verified-id file, without following a symlink. */
    public synchronized Optional<PlayerStatistics> load(UUID verifiedPlayer, boolean scoring) throws IOException {
        var file = file(verifiedPlayer);
        if (!directory(world)) throw new IOException("world folder does not exist");
        if (!directory(players) || !directory(stats)) return Optional.empty();
        return read(file, scoring);
    }

    /** Commit a fully valid new document atomically after confirming an existing one is safe to replace. */
    public synchronized void save(UUID verifiedPlayer, PlayerStatistics current) throws IOException {
        saveSnapshot(verifiedPlayer,Objects.requireNonNull(current).saveJson(),bytes -> {});
    }

    @FunctionalInterface public interface BeforePublish { void accept(byte[] bytes)throws IOException; }

    /** Publish a detached owner snapshot, with an optional recovery journal witness. */
    public synchronized void saveSnapshot(UUID verifiedPlayer,String json,BeforePublish witness)throws IOException {
        Objects.requireNonNull(witness);
        prepareSnapshot(verifiedPlayer,json).publish(witness::accept);
    }

    /** Keep exact formatted bytes and a validated primary before the player's coupled journal write. */
    public synchronized PlayerProgressFiles.PreparedSnapshot prepareSnapshot(UUID verifiedPlayer,String json)throws IOException {
        Path file = file(verifiedPlayer);
        byte[] data = checkedSnapshot(verifiedPlayer,json).bytes();
        PlayerProgressFiles.prepareFolder(world,players,stats);
        var before=PlayerProgressFiles.readJson(file);
        if(before.isPresent())validate(file,before.orElseThrow(),false);
        return new PlayerProgressFiles.PreparedSnapshot(stats,file,before,data);
    }

    /** Exact mined statistic in an existing current verified UUID file.
     * No legacy relocation, new directory or unrelated statistics change. */
    public record CoupledMined(byte[] before,byte[] after){
        public CoupledMined{before=before.clone();after=after.clone();}
        @Override public byte[] before(){return before.clone();}
        @Override public byte[] after(){return after.clone();}
    }
    private byte[] currentMinedBytes(UUID player)throws IOException{
        if(!directory(players)||!directory(stats))throw new IOException("coupled mined statistics require existing owned folder");
        return PlayerProgressFiles.readJson(file(player)).orElseThrow(()->new IOException("coupled mined statistic primary missing")).bytes();
    }
    private static byte[] nextBlockStatistic(UUID player,byte[] before,String type,String item)throws IOException{
        String json=new String(before,StandardCharsets.UTF_8);
        checkedSnapshot(player,json);
        var loaded=PlayerStatistics.decode(json,player+".json",false).stats();
        int old=loaded.value(type,item);
        if(old==Integer.MAX_VALUE)throw new IOException("coupled mined statistic already saturated");
        loaded.award(type,item,1);
        return checkedSnapshot(player,loaded.saveJson()).bytes();
    }
    public synchronized CoupledMined prepareCoupledMined(UUID player)throws IOException{
        byte[] before=currentMinedBytes(player);return new CoupledMined(before,nextBlockStatistic(player,before,"minecraft:mined","minecraft:dirt"));
    }
    public static void validateCoupledMined(UUID player,CoupledMined mined)throws IOException{
        if(!java.util.Arrays.equals(mined.after(),nextBlockStatistic(player,mined.before(),"minecraft:mined","minecraft:dirt")))
            throw new IOException("coupled mined statistic is not one exact ordinary dirt harvest");
    }
    public synchronized CoupledMined prepareCoupledPickedDirt(UUID player)throws IOException{
        byte[] before=currentMinedBytes(player);return new CoupledMined(before,nextBlockStatistic(player,before,"minecraft:picked_up","minecraft:dirt"));
    }
    public static void validateCoupledPickedDirt(UUID player,CoupledMined picked)throws IOException{
        if(!java.util.Arrays.equals(picked.after(),nextBlockStatistic(player,picked.before(),"minecraft:picked_up","minecraft:dirt")))
            throw new IOException("coupled pickup statistic is not one exact ordinary dirt pickup");
    }
    public synchronized CoupledMined prepareCoupledMinedStone(UUID player)throws IOException{
        byte[] before=currentMinedBytes(player);return new CoupledMined(before,nextBlockStatistic(player,before,"minecraft:mined","minecraft:stone"));
    }
    public static void validateCoupledHarvest(UUID player,CoupledMined mined,String block)throws IOException{
        if(!block.equals("minecraft:dirt")&&!block.equals("minecraft:stone")||
                !java.util.Arrays.equals(mined.after(),nextBlockStatistic(player,mined.before(),"minecraft:mined",block)))
            throw new IOException("coupled mined statistic is not exact supported ordinary harvest");
    }
    private static byte[] nextWoodPickaxeMine(UUID player,byte[] before,boolean broken,calcite.world.DeclaredStockHarvest family)throws IOException{
        String json=new String(before,StandardCharsets.UTF_8);checkedSnapshot(player,json);
        var loaded=PlayerStatistics.decode(json,player+".json",false).stats();
        // Calx apply_wear -> apply_mining -> playerDestroy.
        if(broken){
            if(loaded.value("minecraft:broken","minecraft:wooden_pickaxe")==Integer.MAX_VALUE)
                throw new IOException("coupled tool broken statistic saturated");
            loaded.award("minecraft:broken","minecraft:wooden_pickaxe",1);
        }
        if(loaded.value("minecraft:used","minecraft:wooden_pickaxe")==Integer.MAX_VALUE||
                loaded.value("minecraft:mined",family.source())==Integer.MAX_VALUE)throw new IOException("coupled tool statistics saturated");
        loaded.award("minecraft:used","minecraft:wooden_pickaxe",1);
        loaded.award("minecraft:mined",family.source(),1);
        return checkedSnapshot(player,loaded.saveJson()).bytes();
    }
    public synchronized CoupledMined prepareCoupledWoodPickaxeMine(UUID player,boolean broken)throws IOException{
        byte[] before=currentMinedBytes(player);return new CoupledMined(before,nextWoodPickaxeMine(player,before,broken,calcite.world.DeclaredStockHarvest.STONE));
    }
    public static void validateCoupledWoodPickaxeMine(UUID player,CoupledMined stats,boolean broken)throws IOException{
        if(!java.util.Arrays.equals(stats.after(),nextWoodPickaxeMine(player,stats.before(),broken,calcite.world.DeclaredStockHarvest.STONE)))
            throw new IOException("coupled wooden pickaxe native statistics differ");
    }
    public synchronized CoupledMined prepareCoupledPickedCobble(UUID player)throws IOException{
        byte[] before=currentMinedBytes(player);return new CoupledMined(before,nextBlockStatistic(player,before,"minecraft:picked_up","minecraft:cobblestone"));
    }
    public static void validateCoupledPickedHarvest(UUID player,CoupledMined picked,String item)throws IOException{
        if(!item.equals("minecraft:dirt")&&!item.equals("minecraft:cobblestone")||
                !java.util.Arrays.equals(picked.after(),nextBlockStatistic(player,picked.before(),"minecraft:picked_up",item)))
            throw new IOException("coupled pickup statistic is not exact supported harvest pickup");
    }
    public synchronized CoupledMined prepareCoupledUsedCobble(UUID player)throws IOException{
        byte[] before=currentMinedBytes(player);return new CoupledMined(before,nextBlockStatistic(player,before,"minecraft:used","minecraft:cobblestone"));
    }
    public static void validateCoupledUsedCobble(UUID player,CoupledMined used)throws IOException{
        if(!java.util.Arrays.equals(used.after(),nextBlockStatistic(player,used.before(),"minecraft:used","minecraft:cobblestone")))
            throw new IOException("coupled used statistic is not one cobblestone placement");
    }
    public synchronized CoupledMined prepareCoupledHarvestMine(UUID player,boolean broken,calcite.world.DeclaredStockHarvest family)throws IOException{
        byte[] before=currentMinedBytes(player);return new CoupledMined(before,nextWoodPickaxeMine(player,before,broken,family));
    }
    public static void validateCoupledHarvestMine(UUID player,CoupledMined stats,boolean broken,calcite.world.DeclaredStockHarvest family)throws IOException{
        if(!java.util.Arrays.equals(stats.after(),nextWoodPickaxeMine(player,stats.before(),broken,family)))
            throw new IOException("coupled typed harvest mining statistics differ");
    }
    public synchronized CoupledMined prepareCoupledHarvestItem(UUID player,calcite.world.DeclaredStockHarvest family,boolean placing)throws IOException{
        byte[] before=currentMinedBytes(player);return new CoupledMined(before,nextBlockStatistic(player,before,placing?"minecraft:used":"minecraft:picked_up",family.item()));
    }
    public static void validateCoupledHarvestItem(UUID player,CoupledMined stats,calcite.world.DeclaredStockHarvest family,boolean placing)throws IOException{
        if(!java.util.Arrays.equals(stats.after(),nextBlockStatistic(player,stats.before(),placing?"minecraft:used":"minecraft:picked_up",family.item())))
            throw new IOException("coupled typed harvest item statistics differ");
    }
    public enum MinedPhase { BEFORE, AFTER }
    public synchronized MinedPhase coupledMinedPhase(UUID player,CoupledMined mined)throws IOException{
        byte[] actual=currentMinedBytes(player);
        if(java.util.Arrays.equals(actual,mined.after()))return MinedPhase.AFTER;
        if(java.util.Arrays.equals(actual,mined.before()))return MinedPhase.BEFORE;
        throw new IOException("coupled mined statistic is neither exact before nor after");
    }
    public synchronized void preflightCoupledMined(UUID player,CoupledMined mined)throws IOException{
        if(coupledMinedPhase(player,mined)==MinedPhase.BEFORE)
            prepareSnapshot(player,new String(mined.after(),StandardCharsets.UTF_8)).verify();
    }
    public synchronized void rollForwardCoupledMined(UUID player,CoupledMined mined,MinedPhase phase)throws IOException{
        if(coupledMinedPhase(player,mined)!=phase)throw new IOException("coupled mined statistic phase changed");
        if(phase==MinedPhase.AFTER)return;
        var candidate=prepareSnapshot(player,new String(mined.after(),StandardCharsets.UTF_8));
        candidate.verify();if(coupledMinedPhase(player,mined)!=phase)throw new IOException("coupled mined statistic source changed");
        candidate.publish(ignored->{});
        if(coupledMinedPhase(player,mined)!=MinedPhase.AFTER)throw new IOException("coupled mined statistic readback differs");
    }
    private static PlayerProgressFiles.Document checkedSnapshot(UUID verifiedPlayer,String json)throws IOException{
        String name=Objects.requireNonNull(verifiedPlayer)+".json";
        byte[] data=Objects.requireNonNull(json).getBytes(StandardCharsets.UTF_8);
        if(data.length>BYTES_LIMIT)throw new IOException("statistics document exceeds write limit");
        Object parsed;
        try{parsed=JsonReader.parseDocument(json);}
        catch(IllegalArgumentException invalid){throw new IOException("invalid statistics snapshot",invalid);}
        if(!Objects.equals(PlayerStatistics.dataVersion(parsed),MinecraftProtocol.DATA_VERSION)
                ||!PlayerStatistics.fromTree(parsed,name,false).diagnostics().isEmpty())
            throw new IOException("invalid statistics snapshot");
        return new PlayerProgressFiles.Document(parsed,data);
    }

    /** Decode a kept UUID-bound current snapshot, without locating or migrating
     * any legacy name file. The same validation is used by prepareSnapshot. */
    public static HistoricalPlayerProgress.Loaded readPendingSnapshot(UUID verifiedPlayer,String json)throws IOException{
        return HistoricalPlayerProgress.load(true,checkedSnapshot(verifiedPlayer,json).value());
    }

    private Path file(UUID verifiedPlayer) { return stats.resolve(Objects.requireNonNull(verifiedPlayer) + ".json"); }

    private static Optional<PlayerStatistics> read(Path file, boolean scoring) throws IOException {
        var document = PlayerProgressFiles.readJson(file);
        if (document.isEmpty()) return Optional.empty();
        return Optional.of(validate(file,document.orElseThrow(),scoring));
    }

    private static PlayerStatistics validate(Path file,PlayerProgressFiles.Document document,boolean scoring)throws IOException {
        Object parsed = document.value();
        var fixed=HistoricalPlayerProgress.load(true,parsed);
        if(fixed.version()!=null && fixed.version()>MinecraftProtocol.DATA_VERSION)
            throw new IOException("statistics file is newer than this server; original retained");
        if(fixed.fallback()!=HistoricalPlayerProgress.Fallback.NONE)
            throw new IOException("statistics data could not be upgraded; original retained");
        var loaded = PlayerStatistics.fromTree(fixed.data(), file.getFileName().toString(), scoring);
        if (!loaded.diagnostics().isEmpty())
            throw new IOException("invalid statistics data; original retained: " + loaded.diagnostics().getFirst());
        return loaded.stats();
    }
}
