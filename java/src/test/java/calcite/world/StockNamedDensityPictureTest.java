package calcite.world;

import calcite.ServerMain;
import calcite.world.SavedMapRenderer.*;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import javax.imageio.ImageIO;

/** Native CAL-2493 point mode; all stock named definitions and selected
 * noise-settings anchors, not quantized climate values or volume interpolation. */
public final class StockNamedDensityPictureTest {
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    private static final long OTHER=-760192837465L;
    private static List<int[]> points(){
        var p=new ArrayList<int[]>(Arrays.asList(new int[][]{{0,0,0},{-1,-64,-1},{1,319,1},{-736,47,451},
                {-528,64,496},{12,4,-18},{-819,91,207},{9,63,8},{-17,127,-33},{100,0,-100},{100,128,100},
                {-105,255,107},{4096,-64,-4096},{-8192,32,8192},{28000000,127,-28000000}}));
        for(int i=0;i<18;i++)p.add(new int[]{-303+i*19,-72+i*23,401-i*29});
        return List.copyOf(p);
    }
    private static final String[][] RAW={
            {"cedc9362c33b8040117d518006c864682bbb80b9bf153d03c1da2716fd090a60","3d9b9fd04296a5e9813cbbffc3f64dad9d135806ed600b48463ec86908655a6a"},
            {"5d257894a50ef157141951230f27709de85650e1b9ed6e9de4e2e07de7213500","a62af4da44115a1a6f2c9a2e8544636dda88988868223f88b6758805b5ebc1cc"},
            {"5d257894a50ef157141951230f27709de85650e1b9ed6e9de4e2e07de7213500","a62af4da44115a1a6f2c9a2e8544636dda88988868223f88b6758805b5ebc1cc"}
    };
    private static String digest(byte[] b)throws Exception{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(b));}
    private static String pixelDigest(BufferedImage im)throws Exception{
        var b=ByteBuffer.allocate(im.getWidth()*im.getHeight()*4);
        for(int pixel:im.getRGB(0,0,im.getWidth(),im.getHeight(),null,0,im.getWidth()))b.putInt(pixel);
        return digest(b.array());
    }
    private static void raw(StockDensityAssets assets)throws Exception{
        var names=new TreeSet<>(assets.namedFunctions());check(names.size()==55,"all official named density functions");
        String[] settings={"minecraft:overworld","minecraft:nether","minecraft:end"};long[] seeds={42,OTHER};
        for(int i=0;i<settings.length;i++)for(int j=0;j<seeds.length;j++){
            var bytes=ByteBuffer.allocate(names.size()*points().size()*4);
            for(String name:names){
                var field=assets.compilePoint(settings[i],name,seeds[j]);
                for(int[] p:points())bytes.putInt(Float.floatToRawIntBits(field.sample().at(p[0],p[1],p[2])));
            }
            check(digest(bytes.array()).equals(RAW[i][j]),"native raw point receipt "+settings[i]+" seed="+seeds[j]);
        }
        System.out.println("55/55 named official functions, three dimension noise settings, two seeds, 33 points: 10890/10890 exact native raw float bits");
    }
    private static void picture(StockGeneratorRenderer.DensityDrawn d,int w,int h,String min,String max,String expected)throws Exception{
        check(d.image().getWidth()==w&&d.image().getHeight()==h,"native picture size");
        check(HexFormat.of().toHexDigits(Float.floatToRawIntBits(d.least())).equals(min)
                &&HexFormat.of().toHexDigits(Float.floatToRawIntBits(d.most())).equals(max),"native finite point range");
        check(pixelDigest(d.image()).equals(expected),"native direct density picture pixels");
    }
    private static final String OVERWORLD_PIXELS="99df8272ad3a25d7da432755dceae1fb862bc4e4bb212b1541616f8edee91540";
    private static void pictures(Path bundle)throws Exception{
        var over=new Area(-11,-9,5,3);
        picture(StockGeneratorRenderer.density(bundle,42,"overworld","overworld/final_density",over,null,new HeightRange(64,64),2),
                9,7,"be2c051d","3dbf0dd0",OVERWORLD_PIXELS);
        picture(StockGeneratorRenderer.density(bundle,OTHER,"the_nether","nether/base_3d_noise",null,
                new Line(-9,7,5,-6),new HeightRange(-8,17),3),7,9,"bdf864a2","3e43c2d8",
                "fff30e43b1339bbb8a1c91f23f315b3f235120c86394d6671b3f22c69f6b1453");
        picture(StockGeneratorRenderer.density(bundle,42,"the_end","end/islands",new Area(-1028,993,-1004,1017),null,null,3),
                9,9,"3e04dc90","3f000000","7301eb59596e69d6421ace60547ceb86e91f94d2b8eae902c41cdae147568e25");
        var y=StockGeneratorRenderer.density(bundle,42,"the_end","y",null,new Line(7,-5,7,-5),null,16);
        check(y.cut().heights().equals(new HeightRange(0,255)),"End's full dimension rather than 128-high noise bounds");
        picture(y,1,16,"00000000","43700000","6d90bc12e480e6b0ff1acb92a5553cf05c3782c49e30fa4f47dac67cba10f357");
        var original=StockGeneratorRenderer.density(42,"overworld","overworld/ridges",over,null,new HeightRange(64,64),2);
        var named=StockGeneratorRenderer.density(bundle,42,"overworld","overworld/ridges",over,null,new HeightRange(64,64),2);
        check(pixelDigest(original.image()).equals(pixelDigest(named.image()))&&original.least()==named.least()&&original.most()==named.most(),
                "six-root asset-free compatibility");
        System.out.println("223/223 native direct-rendered pixels across new maps/slices/three dimensions; default full End height and asset-free six-root compatibility");
    }
    private static void parallelRows(StockDensityAssets assets)throws Exception{
        int pixels=0;
        for(int mode=0;mode<3;mode++){
            String dimension=List.of("overworld","the_nether","the_end").get(mode);
            String name=List.of("overworld/final_density","nether/base_3d_noise","end/islands").get(mode);
            for(boolean slice:List.of(false,true)){
                Area area=slice?null:new Area(-105,93,-3,260);
                Line line=slice?new Line(13,-24,-107,62):null;
                var heights=slice?new HeightRange(-64,113):new HeightRange(37,37);
                var serial=StockGeneratorRenderer.density(assets,OTHER,dimension,name,area,line,heights,3,1);
                var parallel=StockGeneratorRenderer.density(assets,OTHER,dimension,name,area,line,heights,3,4);
                check(Float.floatToRawIntBits(serial.least())==Float.floatToRawIntBits(parallel.least())
                        &&Float.floatToRawIntBits(serial.most())==Float.floatToRawIntBits(parallel.most())
                        &&pixelDigest(serial.image()).equals(pixelDigest(parallel.image())),"independent row sampling changed picture");
                var a=new java.io.ByteArrayOutputStream();var b=new java.io.ByteArrayOutputStream();
                ImageIO.write(serial.image(),"png",a);ImageIO.write(parallel.image(),"png",b);
                check(Arrays.equals(a.toByteArray(),b.toByteArray()),"parallel PNG bytes changed");
                pixels+=serial.image().getWidth()*serial.image().getHeight();
            }
        }
        System.out.println("native row owner: six stock maps/signed slices, 1/4 workers, "+pixels+" exact pixels, finite extrema and PNG bytes");
    }
    private static void cli(Path bundle)throws Exception{
        Path root=Files.createTempDirectory("stock-density-named");
        try{
            Path assets=Files.createDirectory(root.resolve("assets"));Path alias=assets.resolve("server-26.4.1.jar");
            try{Files.createLink(alias,bundle.toAbsolutePath());}
            catch(IOException|UnsupportedOperationException noLink){Files.copy(bundle,alias);}
            Path png=root.resolve("named.png");
            var args=new ArrayList<>(List.of("--render-generator","vanilla","--assets",assets.toString(),"--seed","42",
                    "--view","density","--function","overworld/final_density","--area","-11,-9,5,3","--y","64","--scale","2","--out",png.toString()));
            check(ServerMain.run(args.toArray(String[]::new))==0&&pixelDigest(ImageIO.read(png.toFile())).equals(OVERWORLD_PIXELS),"actual named density CLI");
            byte[] before=Files.readAllBytes(png);
            args.set(args.indexOf("--function")+1,"minecraft:not_a_density_function");
            check(ServerMain.run(args.toArray(String[]::new))!=0&&Arrays.equals(before,Files.readAllBytes(png)),"unknown name refuses without replacing output");
            args.set(args.indexOf("--function")+1,"minecraft:y");
            Path bad=Files.createDirectory(root.resolve("unverified"));Files.write(bad.resolve("server-26.4.1.jar"),new byte[]{12,34});
            args.set(args.indexOf("--assets")+1,bad.toString());
            check(ServerMain.run(args.toArray(String[]::new))!=0&&Arrays.equals(before,Files.readAllBytes(png)),"unverified bundle refuses");
            System.out.println("actual named-stock CLI, unknown function and unauthenticated bundle refusals preserve PNG");
        }finally{try(var files=Files.walk(root)){for(var f:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}}
    }
    public static void main(String[] args)throws Exception{
        String source=System.getenv("CALCITE_TEST_VANILLA_BUNDLE");
        if(source==null){calcite.test.StandaloneSkip.missing("verified stock bundle");return;}
        Path bundle=Path.of(source);
        var assets=EnvironmentAssets.load(bundle,false,true).stockDensity();
        raw(assets);pictures(bundle);parallelRows(assets);cli(bundle);
    }
}
