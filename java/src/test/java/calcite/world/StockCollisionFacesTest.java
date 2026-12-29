package calcite.world;

import calcite.world.StockCollisionFaces.Piece;
import calcite.world.FeatureRegion.Pos;
import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;

/** Detached native Facts piece/face union witness, including the real
 * existing vertical support/wall-mask caller when verified facts are available. */
public final class StockCollisionFacesTest {
    private static final ByteArrayOutputStream OUT=new ByteArrayOutputStream();
    private static long geometryRows,faceQueries,offsets,callerChecks,full,center,rigid;
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    private static int bit(boolean v){return v?1:0;}
    private static void word(int v){OUT.write(v);OUT.write(v>>>8);OUT.write(v>>>16);OUT.write(v>>>24);}
    private static void f64(double v){long b=Double.doubleToRawLongBits(v);for(int i=0;i<8;i++)OUT.write((int)(b>>>(8*i)));}
    private static void geometry(List<Piece> pieces){
        for(int d=0;d<6;d++){
            boolean n=StockCollisionFaces.nonEmpty(pieces,d),f=StockCollisionFaces.full(pieces,d);
            boolean a=StockCollisionFaces.sturdy(pieces,d,0),b=StockCollisionFaces.sturdy(pieces,d,1),c=StockCollisionFaces.sturdy(pieces,d,2);
            OUT.write(bit(n)|(bit(f)<<1)|(bit(a)<<2)|(bit(b)<<3)|(bit(c)<<4));
            check(a==f,"native full face and FULL support differ");
            full+=bit(a);center+=bit(b);rigid+=bit(c);faceQueries+=5;
        }
        OUT.write(StockCollisionFaces.wallCover(pieces));geometryRows++;
    }
    public static void main(String[] args)throws Exception{
        var reg=VanillaWorldRegistries.v26_4_1();var states=new ArrayList<Integer>();
        String path=System.getenv("CALCITE_TEST_FEATURE_FACTS");
        FeatureFacts facts=path==null?null:FeatureFacts.open(Path.of(path));
        word(reg.blockStates().size());
        for(int state=0;state<reg.blockStates().size();state++){
            geometry(List.of(new Piece(state,0,0,0)));
            boolean moving=StockCollisionFaces.hasOffsetCollision(state);
            OUT.write(bit(moving));
            if(moving)states.add(state);
        }
        word(states.size());
        for(int state:states){
            word(state);
            for(int[] p:new int[][]{{0,0},{1,1},{-1,-1},{16,0},{0,-16},{-17,15},{15,-17},
                    {3242,-1785},{-3242,1785},{29999983,-29999984},{-29999984,29999983},
                    {11,13},{7,3},{-3,5},{24,-6},{-6,24},{17,19},{39,31},{-28,44},{54,-19},
                    {25,25},{12,-9},{-25,34},{18,0},{0,-27},{64,-64},{65,-65},{256,257},
                    {-257,256},{11,-32},{9,27},{-49,48}}){
                var piece=StockCollisionFaces.offsetState(state,p[0],p[1]);
                f64(piece.dx());f64(piece.dy());f64(piece.dz());
                var pieces=List.of(piece);
                geometry(pieces);offsets++;
                var at=new Pos(p[0],0,p[1]);
                for(int d=0;d<6;d++)for(int support=0;support<3;support++){
                    boolean held=StockCollisionFaces.sturdy(pieces,d,support);
                    OUT.write(bit(held));
                    if(facts!=null){
                        check(held==StockCollisionFaces.sturdyAt(facts,state,at,d,support),"actual offline sturdy-at caller differs");
                        callerChecks++;
                    }
                }
                if(facts!=null){
                    for(int d=0;d<2;d++){
                        check(StockVerticalFaces.center(facts,state,at,d)==StockCollisionFaces.sturdy(pieces,d,1),"existing stock center caller differs");
                        callerChecks++;
                    }
                    check(StockVerticalFaces.wallMask(facts,state,at)==StockCollisionFaces.wallCover(pieces),"existing stock wall caller differs");
                    callerChecks++;
                }
            }
        }
        var selected=List.of("air","stone","oak_slab","oak_stairs","oak_fence","cobblestone_wall","honey_block",
                "iron_bars","pointed_dripstone","bamboo","sulfur_spike","water_cauldron","glass_pane","snow")
                .stream().map(n->SurfaceAssets.state("minecraft:"+n)).toList();
        int slab=selected.get(2),stone=selected.get(1);
        geometry(List.of(new Piece(slab,0,0,0),new Piece(slab,0,.5,0)));
        geometry(List.of(new Piece(slab,0,0,0),new Piece(slab,0,.5000001,0)));
        geometry(List.of(new Piece(stone,-.5,0,0),new Piece(stone,.5,0,0)));
        geometry(List.of());
        var r=new WorldgenRandom.Legacy(1451);double[] shifts={-1,-.5,-.0000001,0,.0000001,.5,1};
        for(int i=0;i<4096;i++){
            var pieces=new ArrayList<Piece>();int n=r.nextInt(5)+1;
            for(int j=0;j<n;j++)pieces.add(new Piece(selected.get(r.nextInt(selected.size())),
                    shifts[r.nextInt(7)],shifts[r.nextInt(7)],shifts[r.nextInt(7)]));
            geometry(pieces);
        }
        byte[] raw=OUT.toByteArray();String hash=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(raw));
        if(args.length==1){
            byte[] expected=Files.readAllBytes(Path.of(args[0]));
            check(Arrays.equals(expected,raw),"native stock collision faces differ at "+Arrays.mismatch(expected,raw));
        }
        check(geometryRows==43604&&faceQueries==1308120&&states.size()==52&&offsets==1664
                &&full==42966&&center==111336&&rigid==43088&&raw.length==413172
                &&hash.equals("aedc9ed39247782e9328a324ed3a969f462a9bde898ff057e1d589cb894388c4"),
                "pinned native stock collision faces transcript changed");
        if(facts!=null)check(callerChecks==34944,"stock caller coverage changed");
        System.out.printf("native stock collision faces: %d geometry rows, %d face queries, %d offset states / %d positions, %d FULL %d CENTER %d RIGID; %d existing caller checks; %d bytes SHA %s%n",
                geometryRows,faceQueries,states.size(),offsets,full,center,rigid,callerChecks,raw.length,hash);
    }
}
