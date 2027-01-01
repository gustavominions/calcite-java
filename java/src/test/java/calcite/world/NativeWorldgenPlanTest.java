package calcite.world;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.zip.GZIPInputStream;

/** Seven actual stock plans emitted by native translate() and Plan.write()
 * (Calx d41d6e119a66, release). Shader text stays inert throughout. */
public final class NativeWorldgenPlanTest {
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    private static void refuses(Runnable r){try{r.run();}catch(IllegalArgumentException expected){return;}throw new AssertionError("invalid plan admitted");}
    private static byte[] bytes(ByteBuffer b){byte[] out=new byte[b.getInt()];b.get(out);return out;}
    private static void skipBytes(ByteBuffer b){int n=b.getInt();b.position(b.position()+n);}
    private static void skipSizes(ByteBuffer b){int n=b.getInt();b.position(b.position()+n*4);}
    private static ByteBuffer little(byte[] bytes){return ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);}
    private static String sha(byte[] bytes)throws Exception{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));}

    public static void main(String[] args)throws Exception{
        byte[] nativeBytes;
        if(args.length>=1)nativeBytes=Files.readAllBytes(Path.of(args[0]));
        else try(var gzip=new GZIPInputStream(NativeWorldgenPlanTest.class.getResourceAsStream("native-worldgen-plans-0a957126.bin.gz"))){
            nativeBytes=gzip.readAllBytes();
        }
        check(sha(nativeBytes).equals("fa624b259a2ebdde1ff06eb4bb1f69e195a8cbaf79258a09a6edfe4de57e1134"),"native translated-plan fixture hash");
        var names=List.of("overworld","large_biomes","amplified","nether","end","caves","floating_islands");
        ByteBuffer signedNative=null;
        if(args.length>=4){
            byte[] signed=Files.readAllBytes(Path.of(args[3]));
            check(sha(signed).equals("200cad1d6d2b0376048cc785d6848f7d6ef246de76733078742ee845a15c3814"),"signed-seed native fixture hash");
            signedNative=little(signed);
        }
        ByteBuffer cornerNative=null;
        if(args.length>=5){
            byte[] raw=Files.readAllBytes(Path.of(args[4]));
            check(sha(raw).equals("d6d03acb283745706cc39df0f41012c7fefc524c80dba248cb59eb2d9ced8cf4"),"native corner-only fixture hash");
            cornerNative=little(raw);
        }
        var cornerPlans=new ByteArrayOutputStream();int cornerResults=0,cornerPasses=0;
        var independentPlans=new ByteArrayOutputStream();var signedPlans=new ByteArrayOutputStream();
        var b=little(nativeBytes);int total=0,layers=0,tables=0,passes=0,bytes=0;
        var axisBytes=new ByteArrayOutputStream();var cornerBytes=new ByteArrayOutputStream();
        var surfaceText=new ByteArrayOutputStream();
        var programText=new ByteArrayOutputStream();
        var blockText=new ByteArrayOutputStream();
        var cornerText=new ByteArrayOutputStream();var splineText=new ByteArrayOutputStream();var aquiferText=new ByteArrayOutputStream();
        for(String name:names){
            check(new String(bytes(b),StandardCharsets.UTF_8).equals(name),"native setting order");
            int low=b.getInt(),height=b.getInt(),xz=b.getInt(),ys=b.getInt(),across=b.getInt(),up=b.getInt();
            int grids=b.getInt(),previous=-1;
            for(int i=0;i<grids;i++){int node=b.getInt();check(node>previous,"native grid id order");previous=node;}
            int[] offsets=new int[6];for(int i=0;i<offsets.length;i++)offsets[i]=b.getInt();
            byte[] raw=bytes(b);
            var plan=NativeWorldgenPlan.read(raw);
            check(Arrays.equals(raw,plan.write()),"native byte-for-byte Plan.write roundtrip "+name);
            var owner=new NoiseTerrain(name,3070);
            var level=new NoiseTerrain.Level(low,height);
            var cut=owner.cpuFillReference(-3,5,level);
            var grid=cut.corners();var layout=cut.layout();
            // The stock Java and native compact graph node indices need
            // not be identical; their output grid count and dimensions do.
            check(grid.low()==low&&grid.height()==height&&grid.xz()==xz&&grid.ys()==ys
                    &&grid.across()==across&&grid.up()==up&&grid.grids().size()==grids,"stock corner geometry "+name);
            check(Arrays.equals(offsets,new int[]{layout.states(),layout.marks(),layout.markWords(),layout.heights(),layout.cells(),layout.cellCount()}),"stock fill offsets "+name);
            check(layout.end()==layout.cells()+1+2*layout.cellCount(),"native reserved stride word "+name);
            var stock=plan.stockLayout(grid,layout);
            byte[] independent=owner.nativeStockPlan(cut,-3,5,level).write();
            check(Arrays.equals(raw,independent),"independently constructed full native plan "+name+" at "+Arrays.mismatch(raw,independent));
            independentPlans.writeBytes(independent);
            // A different signed seed cannot share any baked-in layer
            // constants with the first reference. Run the Java constructor
            // again and verify the digest independently sampled by Calx.
            var signedOwner=new NoiseTerrain(name,-730301232145667L);
            var signedCut=signedOwner.cpuFillReference(-3,5,level);
            byte[] signedPlan=signedOwner.nativeStockPlan(signedCut,-3,5,level).write();
            signedPlans.writeBytes(signedPlan);
            if(signedNative!=null){
                check(new String(bytes(signedNative),StandardCharsets.UTF_8).equals(name),"signed native stock order");
                for(int i=0;i<6;i++)signedNative.getInt();
                skipSizes(signedNative);
                for(int i=0;i<6;i++)signedNative.getInt();
                byte[] expected=bytes(signedNative);
                check(Arrays.equals(expected,signedPlan),"signed seed independent native plan "+name+" at "+Arrays.mismatch(expected,signedPlan));
            }
            int[] words=cut.nativeWords();
            // The native facts:none variant returns only the native corner
            // words: no material, marks, levels, cells, or fill kernels.
            var noFill=owner.nativeStockCornerPlan(-3,5,level);
            byte[] noFillBytes=noFill.plan().write();
            check(noFill.reference().layout().equals(grid),"corner-only CPU grid equals fill prefix "+name);
            check(Arrays.equals(noFill.reference().nativeWords(),Arrays.copyOf(words,layout.states())),"exact corner-only CPU result "+name);
            var noFillLayout=NativeWorldgenPlan.read(noFillBytes).stockCornerLayout(grid);
            check(noFillLayout.resultBytes()==layout.states()*4&&noFillLayout.permutationLayers()==stock.permutationLayers()
                    &&noFillLayout.tableLayers()==stock.tableLayers()&&noFillLayout.columns()==stock.columns(),"corner-only native geometry "+name);
            cornerResults+=noFillLayout.resultBytes();cornerPasses+=noFillLayout.passes();cornerPlans.writeBytes(noFillBytes);
            if(cornerNative!=null){
                check(new String(bytes(cornerNative),StandardCharsets.UTF_8).equals(name),"native corner-only order");
                for(int i=0;i<6;i++)cornerNative.getInt();
                skipSizes(cornerNative);
                for(int i=0;i<6;i++)check(cornerNative.getInt()==0,"native no fill receipt geometry");
                byte[] expected=bytes(cornerNative);
                check(Arrays.equals(expected,noFillBytes),"independent native corner-only plan "+name+" at "+Arrays.mismatch(expected,noFillBytes));
            }
            if(name.equals("overworld")){
                refuses(()->noFill.plan().stockLayout(grid,layout));
                refuses(()->plan.stockCornerLayout(grid));
                // Native translates a clipped stock shape, but its grid must
                // not validate the old nominal plan (or vice versa).
                var smaller=owner.nativeStockCornerPlan(-3,5,new NoiseTerrain.Level(low,height-16));
                refuses(()->noFill.plan().stockCornerLayout(smaller.reference().layout()));
                refuses(()->smaller.plan().stockCornerLayout(grid));
                byte[] nonzeroSeed=noFillBytes.clone();var in=little(nonzeroSeed);
                skipBytes(in);skipBytes(in);in.getInt();in.getInt();skipBytes(in);
                check(in.getInt()>=64,"corner-only layer metadata");
                in.putLong(in.position()+48,1L);
                refuses(()->NativeWorldgenPlan.read(nonzeroSeed).stockCornerLayout(grid));
            }
            for(int i=0;i<layout.states();i++){
                int word=words[i];cornerBytes.write(word);cornerBytes.write(word>>>8);cornerBytes.write(word>>>16);cornerBytes.write(word>>>24);
            }
            String lowered=owner.nativeBlockText(cut,-3,5,level);
            check(plan.stockBlockTextMatches(lowered),"actual native edge/blocks/across text "+name);
            blockText.writeBytes(lowered.getBytes(StandardCharsets.UTF_8));
            var noise=plan.bindStockNoise(owner);
            check(noise.layers()==stock.permutationLayers()&&noise.tableCount()==stock.tableLayers(),"actual stock noise/layer binding "+name);
            var generated=owner.nativeCornerText(cut,-3,5,level,noise);
            String program=owner.nativeProgramText(cut,-3,5,level,noise);
            check(plan.stockProgramTextMatches(program),"all actual native stock source "+name);
            programText.writeBytes(program.getBytes(StandardCharsets.UTF_8));
            check(plan.stockCornerTextMatches(generated.kernels()),"native column/corner compiler bytes "+name);
            check(plan.stockSplineTextMatches(generated.curves()),"native spline compiler bytes "+name);
            cornerText.writeBytes(generated.kernels().getBytes(StandardCharsets.UTF_8));
            splineText.writeBytes(generated.curves().getBytes(StandardCharsets.UTF_8));
            if(grids==1){
                if(name.equals("nether")){
                    check(!plan.stockCornerTextMatches(generated.kernels()+" "),"changed corner source");
                    var foreign=plan.bindStockNoise(new NoiseTerrain(name,3070));
                    refuses(()->owner.nativeCornerText(cut,-3,5,level,foreign));
                    refuses(()->owner.nativeAquiferNoiseText(noise));
                }
            }else {
                var functions=owner.nativeAquiferNoiseText(noise);
                check(functions.size()==4&&generated.aquifer().size()==6&&generated.aquifer().subList(0,4).equals(functions),"aquifer functions and surface");
                for(String f:generated.aquifer().subList(4,6)){
                    check(plan.stockAquiferFunctionMatches(f),"actual native exclusion/surface "+name);
                    surfaceText.writeBytes(f.getBytes(StandardCharsets.UTF_8));
                }
                for(String function:functions){
                    check(plan.stockAquiferFunctionMatches(function),"actual native aquifer function "+name);
                    aquiferText.writeBytes(function.getBytes(StandardCharsets.UTF_8));
                }
                if(name.equals("overworld")){
                    check(!plan.stockSplineTextMatches(generated.curves()+" "),"changed spline text");
                    check(!plan.stockAquiferFunctionMatches(functions.getFirst()+" "),"changed aquifer text");
                }
            }
            var edge=new NativeTerrainCorners.Layout(-1874999,1874998,grid.low(),grid.height(),grid.xz(),grid.ys(),
                    grid.across(),grid.up(),grid.floorY(),grid.grids());
            for(var footprint:List.of(grid,edge)){
                int[] axes=noise.axes(footprint);
                check(axes.length==3*grid.up()*noise.tableCount()+4*grid.across()*noise.tableCount(),"axis geometry");
                for(int word:axes){axisBytes.write(word);axisBytes.write(word>>>8);axisBytes.write(word>>>16);axisBytes.write(word>>>24);}
            }

            check(stock.resultBytes()==cut.nativeWords().length*4&&plan.resultBytes()==stock.resultBytes(),"stock actual result bytes "+name);
            if(name.equals("overworld")){
                rejects(raw,grid,layout);
                refuses(()->plan.bindStockNoise(new NoiseTerrain("overworld",3071)));
                refuses(()->plan.bindStockNoise(new NoiseTerrain("end",3070)));
                refuses(()->owner.nativeBlockText(cut,-2,5,level));
                refuses(()->new NoiseTerrain(name,3070).nativeBlockText(cut,-3,5,level));
                check(!plan.stockBlockTextMatches(lowered+" "),"changed block text");
                check(!plan.stockProgramTextMatches(program.replace("#define SEA (63)","#define SEA (62)")),"changed assembled stock facts");
                refuses(()->owner.nativeProgramText(cut,-2,5,level,noise));
                refuses(()->owner.nativeStockPlan(cut,-2,5,level));
                refuses(()->signedOwner.nativeStockPlan(cut,-3,5,level));
            }
            if(layout.cellCount()==0)check(cut.nativeWords()[layout.cells()]==0,"unused CPU carrier word");
            layers+=stock.permutationLayers();tables+=stock.tableLayers();passes+=stock.passes();total+=stock.resultBytes();bytes+=raw.length;
            System.out.printf("%s: %d grids, %d permutation layers, %d table layers, %d columns, %d passes, %d result bytes/%d chunks%n",
                    name,grids,stock.permutationLayers(),stock.tableLayers(),stock.columns(),stock.passes(),stock.resultBytes(),stock.most());
        }
        check(!b.hasRemaining()&&(signedNative==null||!signedNative.hasRemaining())&&(cornerNative==null||!cornerNative.hasRemaining()),"extra fixture records");
        byte[] noFill=cornerPlans.toByteArray();
        check(noFill.length==450394&&sha(noFill).equals("b5ab78902a43ad2247117936d54df0d03edc3eaf43d0684e9eaa8b4a7359c1fb"),"native corner-only Plan.write SHA");
        check(cornerResults==81228&&cornerPasses==25,"native corner-only result geometry");
        System.out.printf("native corner-only stock plans: %d exact serialized bytes, %d CPU result bytes, %d passes%n",noFill.length,cornerResults,cornerPasses);
        byte[] signed=signedPlans.toByteArray(),built=independentPlans.toByteArray();
        check(built.length==503023&&signed.length==503023&&sha(signed).equals("c686b82435b6e5dd7c00cc921f0a6e4f5462c55150c4613f76e22a0a46478782"),"signed seed native Plan.write SHA");
        System.out.printf("native independent stock plan construction: %d exact serialized bytes, 14 plans across two seeds%n",built.length+signed.length);
        byte[] axes=axisBytes.toByteArray();
        check(axes.length==619808&&sha(axes).equals("9538f6e067b655eceac9b0840d17b79d9bade3916c48f43b1a891069295b0f10"),"native CPU axes transcript");
        if(args.length>=2)check(Arrays.equals(axes,Files.readAllBytes(Path.of(args[1]))),"native CPU axes bytes");
        byte[] corners=cornerBytes.toByteArray(),text=blockText.toByteArray();
        check(corners.length==81228&&sha(corners).equals("605aca2a985c6ae7f72ce99b9356a7fb522a585587c98915ecde203311bd83ca"),"native Program corner order/words");
        if(args.length>=3)check(Arrays.equals(corners,Files.readAllBytes(Path.of(args[2]))),"native Program corner bytes");
        check(text.length==16241&&sha(text).equals("baf06ee878c168c82fedcd45cf8662910ed0fb95a229a665ad17c5019391013b"),"native block source suffix sha");
        System.out.printf("native Program corners: %d exact raw f32; generated edge/blocks/across: %d exact native source bytes%n",corners.length/4,text.length);
        byte[] ct=cornerText.toByteArray(),sp=splineText.toByteArray(),aq=aquiferText.toByteArray();
        check(ct.length==51230&&sha(ct).equals("2e35ca9b6bb2ba0d6130d622f70ff15188afc08d26f4d270e15defc4706cc2be"),"native stock column/corner source SHA");
        check(sp.length==131524&&sha(sp).equals("a6a890bd34051315b929412d32ce447e40a8d391e27ca1b4f3ec385de3d97007"),"native stock spline source SHA");
        check(aq.length==2751&&sha(aq).equals("2cd82bf967ac08c25fb6e94df3ba4efa9688142900cc8f4a097c9e386160c914"),"native direct aquifer source SHA");
        byte[] sx=surfaceText.toByteArray(),full=programText.toByteArray();
        check(sx.length==10953&&sha(sx).equals("da78785b95b6830a1f66f28ae3be3018a5f0f0ad2ad2d9ec27d8aa2998b34e42"),"native exclusion/surface source SHA");
        check(full.length==267384&&sha(full).equals("88378cf5b7adab36071495209b406bcfdfab9719db7a6c6140e252f49f0554f1"),"complete native stock source SHA");
        System.out.printf("complete inert native source: %d bytes SHA %s%n",full.length,sha(full));
        System.out.printf("native exclusion/FindTop source: %d bytes SHA %s%n",sx.length,sha(sx));
        System.out.printf("native compiler: %d all-stock columns/corners bytes, %d spline bytes, %d direct aquifer function bytes%n",ct.length,sp.length,aq.length);
        System.out.printf("native stock axes: %d exact i32/f32 words; real layer/scale binding of all seven presets%n",axes.length/4);
        System.out.printf("native stock plans: %d exact serialized bytes, %d layers, %d table bindings, %d passes, %d CPU result bytes, seven presets%n",
                bytes,layers,tables,passes,total);
    }

    private static void rejects(byte[] raw,NativeTerrainCorners.Layout grid,NativeTerrainFill.Layout fill){
        refuses(()->NativeWorldgenPlan.read(Arrays.copyOf(raw,raw.length-1)));
        refuses(()->NativeWorldgenPlan.read(Arrays.copyOf(raw,raw.length+1)));
        byte[] corrupted=raw.clone();corrupted[4]=(byte)0xc0;refuses(()->NativeWorldgenPlan.read(corrupted));
        byte[] badDoubles=raw.clone();var d=little(badDoubles);skipBytes(d);skipBytes(d);d.putInt(2);
        refuses(()->NativeWorldgenPlan.read(badDoubles));
        byte[] zeroMost=raw.clone();little(zeroMost).putInt(zeroMost.length-4,0);
        refuses(()->NativeWorldgenPlan.read(zeroMost));
        byte[] badOutput=raw.clone();little(badOutput).putInt(badOutput.length-8,0);
        refuses(()->NativeWorldgenPlan.read(badOutput));
        byte[] badArg=raw.clone();var arg=little(badArg);skipBytes(arg);skipBytes(arg);arg.getInt();
        int constants=arg.getInt();for(int i=0;i<constants;i++)skipBytes(arg);
        skipSizes(arg);skipSizes(arg);arg.getInt();skipBytes(arg);arg.getInt();arg.getInt();arg.getInt();arg.putInt(1000);
        refuses(()->NativeWorldgenPlan.read(badArg));
        // Syntactically valid but not a native stock layer binding.
        byte[] badPerm=raw.clone();var p=little(badPerm);skipBytes(p);skipBytes(p);p.getInt();p.getInt();
        int size=p.getInt();check(size>=256,"native permutation fixture");
        badPerm[p.position()+1]=badPerm[p.position()];
        refuses(()->NativeWorldgenPlan.read(badPerm).stockLayout(grid,fill));
        byte[] badStride=raw.clone();var s=little(badStride);skipBytes(s);skipBytes(s);s.getInt();
        int count=s.getInt();for(int i=0;i<count;i++)skipBytes(s);
        skipSizes(s);check(s.getInt()==7,"native scratch fixture");
        int stride=s.position()+3*4;s.putInt(stride,s.getInt(stride)+4);
        refuses(()->NativeWorldgenPlan.read(badStride).stockLayout(grid,fill));
    }
}
