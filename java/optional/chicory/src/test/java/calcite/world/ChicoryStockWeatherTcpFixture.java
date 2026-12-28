package calcite.world;

import calcite.LocatorStockWorldFixture;
import calcite.plugin.*;
import calcite.plugin.wasm.ChicoryEndpoint;
import calcite.runtime.*;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import java.net.*;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import static calcite.world.LocalStockMenuTcpTest.*;

/** A real encrypted stock session alongside the explicit Wasm1.23 world-state profile. */
public final class ChicoryStockWeatherTcpFixture {
    public static void main(String[] args)throws Exception{
        Path assets=Path.of(Objects.requireNonNull(System.getenv("CALCITE_TEST_PLAY_ASSETS")));
        var tmp=Files.createTempDirectory("chicory-stock-world-state");var root=tmp.resolve("world");
        var oldErr=System.err;var capture=new java.io.ByteArrayOutputStream();
        try{
            StockWorldInitializer.createFlat(root,assets,42);
            var dir=Files.createDirectories(root.resolve("dimensions/minecraft/overworld/region"));
            for(int x=-4;x<=4;x++)for(int z=-4;z<=4;z++){
                var at=new ChunkPos(x,z);var doc=ChunkNbtDocument.createFull(at,-4);
                var f=new LinkedHashMap<>(doc.tag().children());f.put("isLightOn",new ByteTag((byte)1));f.put("block_entities",new ListTag(0,List.of()));
                try(var file=AnvilRegionFile.open(dir,at.regionX(),at.regionZ(),false)){
                    doc.withTag(new CompoundTag(f)).writeTo(file,AnvilCompression.DEFLATE,1);}
            }
            var saves=new PlayerSaveFiles(root.resolve("players/data"),Clock.systemUTC());
            saves.save(A.id(),PlayerSaveFiles.withPose(new CompoundTag(Map.of("playerGameType",new IntTag(1))),OVER,
                    new SavedPlayerPosition.Position(1.5,64,1.5),new SavedPlayerPosition.Rotation(0,0)));
            byte[] bytes=HexFormat.of().parseHex(Files.readString(Path.of("fixtures/stock-weather.hex")).replaceAll("\\s",""));
            var manifest=new CalciteV1LoaderPreview.Descriptor("almanac",1,23,List.of(779L),List.of("events","world_write"));
            try{ChicoryEndpoint.module("almanac",bytes).open();throw new AssertionError("default ABI linked stock world-state");}
            catch(IllegalArgumentException refused){check(refused.getMessage().contains("requires ABI 1.23"),"default import denial "+refused);}
            try{ChicoryEndpoint.stockWorldStateModule(new CalciteV1LoaderPreview.Descriptor("almanac",1,22,List.of(779L),List.of("events","world_write")),bytes);throw new AssertionError("underdeclared ABI");}
            catch(IllegalArgumentException expected){}
            var approved=ChicoryEndpoint.stockWorldStateModule(manifest,bytes);
            try(var redirected=new java.io.PrintStream(capture,true,java.nio.charset.StandardCharsets.UTF_8)){
                System.setErr(redirected);
                ChicoryStockWorldStateTcpFixture.exercise(root,assets,tmp.resolve("plugin-data"),approved);
            }finally{System.setErr(oldErr);}
            String log=capture.toString(java.nio.charset.StandardCharsets.UTF_8);
            check(log.lines().filter(l->l.contains("weather-cancelled")).count()==1&&
                    log.lines().filter(l->l.contains("weather-edited")).count()==1&&log.contains("weather-committed"),
                    "guest weather callbacks and committed row "+log);
            try(var save=SavedWorldStart.open(root)){
                var bank=save.stockWeatherStart();
                var local=bank.overrides().get(OVER);
                check(local!=null&&local.raining()&&!local.thundering()&&local.rainTime()>0&&
                        !bank.shared().raining()&&!bank.shared().thundering(),"cold independent local weather "+bank);
            }
            System.out.println("stock guest weather: rollback, cancel, edit, local persistence and shared untouched");
        }finally{System.setErr(oldErr);try(var files=Files.walk(tmp)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
