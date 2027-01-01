package calcite.world;

import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.CompoundTag;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import static calcite.world.JigsawPools.*;

/** The raw single/legacy order lane has no independent random stream or transformed-palette state. */
public final class NativeJigsawSingleOrderTest {
    private static void check(boolean condition,String message) {
        if(!condition)throw new AssertionError(message);
    }

    private static void connectorOrder() {
        var scratch=new SingleOrder();
        var origin=new Point(-1001,31,999);
        var dirs=Direction.values();
        int orders=0,checks=0;
        // Reuse a capacity grown to 128 across shorter palettes and empty attempts.
        for(int n:new int[]{128,0,7,2,31,1,16,0}) {
            var palette=new ArrayList<Connector>();
            for(int i=0;i<n;i++)palette.add(new Connector(new Point(i,i&3,-i),dirs[i%6],dirs[(i/6)%6],
                    (i&1)!=0,i%5==0?null:"piece"+i,EMPTY,"target",i%9,(i%7)-3));
            for(long seed=0;seed<16;seed++)for(int turn=0;turn<4;turn++)for(boolean legacy:List.of(true,false)) {
                var a=legacy?WorldgenRandom.legacy(seed):WorldgenRandom.xoroshiro(seed);
                var b=legacy?WorldgenRandom.legacy(seed):WorldgenRandom.xoroshiro(seed);
                var old=placedConnectors(palette,origin,turn,a);
                scratch.prepare(palette,b);
                check(scratch.size()==old.size(),"order prefix");
                for(int i=0;i<old.size();i++){
                    var raw=scratch.get(i);
                    var placed=raw.at(origin,turn);
                    check(placed.equals(old.get(i)), "rotated stable order");
                    for(var front:dirs)for(var top:dirs)for(boolean roll:List.of(false,true)){
                        var source=new Connector(origin,front,top,roll,"source",EMPTY,
                                raw.name()==null?"other":raw.name(),0,0);
                        check(source.attachesTurned(raw,turn)==source.attaches(placed),"raw attachment rotation");
                        var mismatch=new Connector(origin,front,top,roll,"source",EMPTY,"other",0,0);
                        check(mismatch.attachesTurned(raw,turn)==mismatch.attaches(placed),"name/refusal");
                        checks+=2;
                    }
                }
                try { scratch.get(n); throw new AssertionError("stale order prefix"); }
                catch(IndexOutOfBoundsException expected) {}
                check(a.nextLong()==b.nextLong(),"RNG tail");
                orders++;
            }
        }
        System.out.printf("%d stable orders and RNG tails; %d raw attachment comparisons%n",orders,checks);
    }

    // Each row is an independent single 'starts' operation of the pinned native
    // adapter, using the first two coordinates of the named sealed corpus case.
    private static final String RECEIPTS="""
            abandoned_camp_bamboo_jungle 4076877555133992486 minecraft:overworld -64 384 minecraft:bamboo_jungle 7 -12 1003 f765b1b17ece0e3bf833bf9bbfa13d709d4b1eb9bc1ff5c3c23ab0e3537472aa
            abandoned_camp_bamboo_jungle 4076877555133992486 minecraft:overworld -64 384 minecraft:bamboo_jungle 61 -11 9971 4375b0eaa680213694abe8e73f9c3eb4fc2c9fb48114c377ee63d7c42a0f1cfc
            abandoned_camp_forest 1 minecraft:overworld -64 384 minecraft:forest 23 -15 999 05971fc0b7993fe3de628596d694974dc652b712c8b392899b05c6532ea0aef9
            abandoned_camp_forest 1 minecraft:overworld -64 384 minecraft:forest 40 -21 999 249f384ad22dfdc6c2dd3866c24d4da4c0155f2cd0ab2669667a1ba0cf9058d9
            ancient_city 6921942831087716449 minecraft:overworld -64 384 minecraft:deep_dark 0 -22 44601 d88b9cc823d2af59cdae704492e012aa0eb0f1444270750a7c556b0d1ff80044
            ancient_city 6921942831087716449 minecraft:overworld -64 384 minecraft:deep_dark 26 -20 42770 fd9e2c1782592214dfa88d9d06214ff8d40cc43c771c4c01217f60d7cbebf7f7
            bastion_remnant -1709606389069856223 minecraft:nether 0 256 minecraft:crimson_forest -6 21 93984 3e8c5252fc2e4639e3a05fff73fa54c5b35228d9ae25e0672ac771f7aacf3d2c
            bastion_remnant -1709606389069856223 minecraft:nether 0 256 minecraft:crimson_forest 12 5 11031 e7d0cd0f6e47c137e48380cca22115aba67a255f6f48d87da4bc7951327d34e5
            pillager_outpost 5549888261434421016 minecraft:overworld -64 384 minecraft:taiga 67 0 5480 50aaa2601a7a22e458eb0dd50be1713afb5f0efd9199247782f04beb69e7af94
            pillager_outpost 5549888261434421016 minecraft:overworld -64 384 minecraft:taiga 116 8 5508 91135ef4b236a0e9c3d1a08059d3815aca5beea41dd07079198ee08792959ce2
            trail_ruins -291162196506428791 minecraft:overworld -64 384 minecraft:old_growth_birch_forest 21 -11 11179 5e5b8f3f4407c55b92fc9d73f94e2e2c0645638fe5a56c78abbfa25128d2ca1e
            trail_ruins -291162196506428791 minecraft:overworld -64 384 minecraft:old_growth_birch_forest 48 -28 10169 b4921cdd928dad9457f56b2047c08473b62cc044ada7e5f541113d181922c6c3
            trial_chambers -5383517710411233858 minecraft:overworld -64 384 minecraft:dark_forest 9 -28 126145 f10837e3d89506bc2ca558c8e94e49174ffbfea56c592b4f6bd045d9f6e927e4
            trial_chambers -5383517710411233858 minecraft:overworld -64 384 minecraft:dark_forest 41 -15 118507 dfecef20c099799d504e6e26a276758393b6c5709e65f4d6ea6091c4fe128c64
            village_desert -9223372036854775808 minecraft:overworld -64 384 minecraft:desert -9 -34 46305 fb2da7209bb1d568793c27830980ab2336a4abaf71ed3efeb8f3646acd171d58
            village_desert -9223372036854775808 minecraft:overworld -64 384 minecraft:desert 19 -15 48957 55ad806fb8cff7b30aef57dab0e76bf1fab68b531d0db41ea14b1c661ee077f5
            village_plains -9223372036854775808 minecraft:overworld -64 384 minecraft:plains 19 -15 88022 f913c4e15d7814f1a5710a20d7b078b09622862832e34fce84edb2a9f5684673
            village_plains -9223372036854775808 minecraft:overworld -64 384 minecraft:plains 35 -34 76442 f262f8f4ecf38c4e885096abcc542b3596357389953119a709f748031eee9c43
            village_savanna 5499207350216220057 minecraft:overworld -64 384 minecraft:savanna -13 -30 50976 420ed0b17203a4536d4b3228bbbebed8415d61f9c0a12bf1a93fa4f07f62d256
            village_savanna 5499207350216220057 minecraft:overworld -64 384 minecraft:savanna 19 -18 50983 384cfb43f9c34366bb6a3084091a6fa1cdeeb3f41dc0d89d1f7766b74d9cabd9
            village_snowy 333726423448728890 minecraft:overworld -64 384 minecraft:snowy_plains 4 24 60523 41142c0362b6af93c14372db64bfc324ca1886460c27f791a23063532f1a0941
            village_snowy 333726423448728890 minecraft:overworld -64 384 minecraft:snowy_plains 58 10 82912 f1351a70f4aa282304aaca7619c61a6f431b55abbd07d87b0b7b4427e621f79d
            village_taiga 7621744402301515160 minecraft:overworld -64 384 minecraft:taiga 25 9 56452 572b91033906ffcf53007a15c2d5df4f1ab9c9869cb4b5a4e0e0c09e41986603
            village_taiga 7621744402301515160 minecraft:overworld -64 384 minecraft:taiga 48 22 76204 068acf855e403f68e9d7a62f69f9043656f5c3e62d106e29fdc757f19b43b956
            """;

    private static void physicalStarts() throws Exception {
        String bundle=System.getenv("CALCITE_TEST_JIGSAW_BUNDLE");
        if(bundle==null||bundle.isBlank()){
            System.out.println("Native jigsaw stock/cold replay skipped: supply the bundle and verified assets");
            return;
        }
        var pools=JigsawPools.openStock(Path.of(bundle));
        check(pools.completeStock(),"authenticated stock catalog");
        var structures=StructureAssets.open(Path.of(System.getenv("CALCITE_TEST_STRUCTURE_ASSETS")));
        var surface=SurfaceAssets.open(Path.of(System.getenv("CALCITE_TEST_SURFACE_ASSETS")));
        Path directory=Files.createTempDirectory("native-jigsaw-single-order-");
        int rows=0,pieces=0,positiveRows=0;long bytes=0;
        try {
            String previous="";
            StructureStarts owner=null;
            for(String line:RECEIPTS.strip().split("\\R")){
                String[] x=line.strip().split("\\s+");
                String name=x[0],settings=x[2];
                int minY=Integer.parseInt(x[3]),height=Integer.parseInt(x[4]);
                long seed=Long.parseLong(x[1]);
                if(!name.equals(previous)){
                    var source=ClimateBiomeSource.read(Map.of("type","minecraft:fixed","biome",x[5]));
                    var placement=new StructurePlacements(structures,settings,seed,source);
                    owner=new StructureStarts(surface,structures,placement,seed,settings,new NoiseTerrain.Level(minY,height),source,pools);
                    previous=name;
                }
                var pos=new ChunkPos(Integer.parseInt(x[6]),Integer.parseInt(x[7]));
                var starts=owner.startsAt(pos.x(),pos.z());
                // Count positive jigsaw starts separately from weighted non-jigsaw controls.
                int positive=0;
                for(var start:starts)for(var piece:start.pieces())if(piece.id().equals("minecraft:jigsaw"))positive++;
                if(positive>0)positiveRows++;else System.out.println("non-jigsaw control: "+name+" "+pos);
                pieces+=positive;
                var tags=StructureStarts.keyedTags(starts);
                byte[] receipt=NbtCodec.writeNetwork(tags);
                check(receipt.length==Integer.parseInt(x[8]),name+": native result size");
                check(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(receipt)).equals(x[9]),name+": native saved metadata digest");
                bytes+=receipt.length;

                var doc=ChunkNbtDocument.createFull(pos,minY>>4);
                var fields=new LinkedHashMap<>(doc.tag().children());
                fields.put("structures",new CompoundTag(Map.of("starts",tags,"References",new CompoundTag(Map.of()))));
                doc=doc.withTag(new CompoundTag(fields));
                Path region=directory.resolve(Integer.toString(rows));
                Files.createDirectory(region);
                try(var file=AnvilRegionFile.open(region,pos.regionX(),pos.regionZ(),true)){
                    doc.writeTo(file,AnvilCompression.DEFLATE,17);
                }
                try(var file=AnvilRegionFile.openReadOnly(region,pos.regionX(),pos.regionZ())){
                    var cold=ChunkNbtDocument.readFrom(file,pos).orElseThrow();
                    check(Arrays.equals(doc.bytes(),cold.bytes()),name+": physical chunk bytes");
                    var saved=(CompoundTag)cold.tag().children().get("structures");
                    check(Arrays.equals(receipt,NbtCodec.writeNetwork(saved.children().get("starts"))),name+": cold starts bytes");
                }
                rows++;
            }
        } finally {
            try(var paths=Files.walk(directory)){
                for(Path path:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(path);
            }
        }
        check(rows==24&&positiveRows==23&&pieces==2033&&bytes==1120122,"native receipt totals");
        System.out.printf("%d physical cold starts (%d jigsaw-positive), %d jigsaw pieces, %d exact native start bytes%n",rows,positiveRows,pieces,bytes);
    }

    public static void main(String[] args) throws Exception {
        connectorOrder();
        physicalStarts();
    }
}
