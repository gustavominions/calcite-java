package calcite.world;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Offline data codec of D2619 gpu.plan. Text and buffer constants remain
 * inert; the decoded record cannot execute a kernel or supply terrain. */
final class NativeWorldgenPlan {
    private static final int MAX_FRAME=16<<20, MAX_LIST=65_536, CHUNK_BYTES=64<<20;
    record Pass(String kernel,int items,int once,List<Integer> args) {
        Pass { args=List.copyOf(args); }
    }
    record StockLayout(int permutationLayers,int tableLayers,int columns,int resultBytes,int most,int passes){}
    private final String source,options;
    private final boolean doubles;
    private final List<byte[]> constants;
    private final List<Integer> once,each,outputs;
    private final List<Pass> passes;
    private final int most;
    private final boolean localStock;

    private NativeWorldgenPlan(String source,String options,boolean doubles,List<byte[]> constants,
            List<Integer> once,List<Integer> each,List<Pass> passes,List<Integer> outputs,int most,boolean localStock) {
        this.source=source;this.options=options;this.doubles=doubles;this.localStock=localStock;
        this.constants=List.copyOf(constants);this.once=List.copyOf(once);this.each=List.copyOf(each);
        this.passes=List.copyOf(passes);this.outputs=List.copyOf(outputs);this.most=most;
        int first=1+constants.size()+once.size(),last=first+each.size();
        if(most==0)throw invalid("zero batch size");
        for(int o:outputs)if(o<first||o>=last)throw invalid("output is not per-chunk");
        for(var pass:passes)for(int arg:pass.args)if(arg>=last)throw invalid("buffer outside layout");
        if(resultBytes()>CHUNK_BYTES)throw invalid("result exceeds offline byte budget");
    }
    private static IllegalArgumentException invalid(String reason){return new IllegalArgumentException("native plan: "+reason);}
    private static ByteBuffer little(byte[] bytes){return ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);}

    /** Native translate's selected-stock data layout. Inputs are freshly
     * constructed by the actual Java reference owners. No external plans
     * are consulted, compiled or dispatched. */
    static NativeWorldgenPlan stock(String source,NativeNoiseLayers.Construction layers,int columns,
                                   NativeTerrainCorners.Layout grid,NativeTerrainFill.Layout fill){
        int n=layers.tableCount(),nx=grid.across(),ny=grid.up(),flat=nx*nx,points=flat*ny;
        boolean filling=fill!=null;
        int result=(filling?fill.end():grid.words())*4,height=grid.height(),cells=filling?fill.cellCount():0;
        var once=List.of(n*ny*4,n*ny*8);
        var each=stockEach(n,nx,columns,flat,result,height,cells,filling);
        var passes=stockPasses(n,ny,flat,points,columns,cells,height,filling);
        var plan=new NativeWorldgenPlan(source,"-cl-fp32-correctly-rounded-divide-sqrt",true,
                layers.constants(),once,each,passes,List.of(11),Math.max(1,Math.min(256,CHUNK_BYTES/result)),true);
        plan.stockLayout(grid,fill);
        return plan;
    }

    /** Native write/read fields in exact order; reject trailing data and
     * unreasonable sizes in this standalone (non-helper) reader. */
    static NativeWorldgenPlan read(byte[] frame) {
        if(frame.length>MAX_FRAME)throw invalid("frame exceeds offline byte budget");
        var r=new Reader(frame);
        String source=r.text(),options=r.text();
        int useDoubles=r.count();
        if(useDoubles>1)throw invalid("not a canonical doubles word");
        var constants=new ArrayList<byte[]>();
        int n=r.listCount();for(int i=0;i<n;i++)constants.add(r.bytes());
        var once=r.sizes();var each=r.sizes();
        var passes=new ArrayList<Pass>();
        n=r.listCount();
        for(int i=0;i<n;i++)passes.add(new Pass(r.text(),r.count(),r.count(),r.sizes()));
        var outputs=r.sizes();int most=r.count();
        if(r.in.hasRemaining())throw invalid("trailing plan data");
        return new NativeWorldgenPlan(source,options,useDoubles!=0,constants,once,each,passes,outputs,most,false);
    }

    byte[] write() {
        var w=new Writer();
        w.text(source);w.text(options);w.count(doubles?1:0);
        w.count(constants.size());for(byte[] constant:constants)w.bytes(constant);
        w.sizes(once);w.sizes(each);
        w.count(passes.size());
        for(var pass:passes){w.text(pass.kernel);w.count(pass.items);w.count(pass.once);w.sizes(pass.args);}
        w.sizes(outputs);w.count(most);
        return w.out.toByteArray();
    }

    /** Only the verified in-process translator may construct an offline
     * host batch. Deserializing even an identical stock frame is not a
     * way to acquire a producer or use device results. */
    NativeWorldgenBatch hostBatch(){
        if(!localStock)throw invalid("host geometry requires a locally constructed stock plan");
        return new NativeWorldgenBatch(constants.stream().map(a->a.length).toList(),
                once,each,passes,outputs.getFirst(),most);
    }

    long resultBytes() {
        int first=1+constants.size()+once.size();long size=0;
        for(int output:outputs)size+=each.get(output-first);
        return size;
    }

    /** Verify the actual translated stock graph's buffer geometry against
     * an independently generated CPU receipt. No shader translation is
     * asserted here, and the plan is never used by the terrain owner. */
    StockLayout stockCornerLayout(NativeTerrainCorners.Layout grid){return stockLayout(grid,null);}
    StockLayout stockLayout(NativeTerrainCorners.Layout grid,NativeTerrainFill.Layout fill) {
        boolean filling=fill!=null;
        if(!doubles||!options.equals("-cl-fp32-correctly-rounded-divide-sqrt")||source.isEmpty()
                ||constants.size()!=5||once.size()!=2||each.size()!=(filling?7:4)||!outputs.equals(List.of(11)))
            throw invalid("not the stock buffer layout");
        int nx=grid.across(),ny=grid.up(),points=nx*nx*ny,flat=nx*nx;
        int perms=constants.get(0).length,lay=constants.get(1).length,
            amps=constants.get(2).length,places=constants.get(3).length,scales=constants.get(4).length;
        if(perms%256!=0||amps%4!=0)throw invalid("partial layer table");
        int permutationLayers=perms/256,tableLayers=amps/4;
        if(lay!=Math.max(1,permutationLayers)*64||places!=amps||scales!=tableLayers*16)
            throw invalid("layer table counts differ");
        verifyLayers(permutationLayers,tableLayers);
        if(each.get(2)%(flat*4)!=0)throw invalid("partial column buffer");
        int columns=each.get(2)/(flat*4),result=(filling?fill.end():grid.words())*4,height=grid.height(),cells=filling?fill.cellCount():0;
        if(!filling){
            var metadata=little(constants.get(1));
            for(int k=0;k<metadata.capacity();k+=64)if(metadata.getLong(k+48)!=0||metadata.getLong(k+56)!=0)
                throw invalid("corner-only plan contains aquifer seeds");
        }
        if(!once.equals(List.of(tableLayers*ny*4,tableLayers*ny*8))||
           !each.equals(stockEach(tableLayers,nx,columns,flat,result,height,cells,filling)))
            throw invalid("stock scratch/stride differs");
        if((filling&&fill.states()!=grid.words())||most!=Math.max(1,Math.min(256,CHUNK_BYTES/result)))
            throw invalid("stock result batch differs");
        var expected=stockPasses(tableLayers,ny,flat,points,columns,cells,height,filling);
        if(!passes.equals(expected))throw invalid("stock pass order/arguments differ");
        return new StockLayout(permutationLayers,tableLayers,columns,result,most,passes.size());
    }

    private static List<Integer> stockEach(int n,int nx,int columns,int flat,int result,int height,int cells,boolean filling){
        var each=new ArrayList<>(List.of(n*2*nx*4,n*2*nx*4,columns*flat*4,result));
        if(filling)each.addAll(List.of(((height+15)/16)*256*4,27*19*4,Math.max(1,cells)*32));
        return each;
    }

    private static List<Pass> stockPasses(int tableLayers,int ny,int flat,int points,int columns,int cells,int height,boolean filling){
        var expected=new ArrayList<Pass>();
        if(tableLayers>0){
            expected.add(new Pass("axisy",tableLayers,ny,List.of(2,4,5,6,7)));
            expected.add(new Pass("axes",tableLayers,0,List.of(2,4,5,0,8,9)));
        }
        if(columns>0)expected.add(new Pass("columns",flat,0,List.of(1,2,0,10)));
        expected.add(new Pass("corners",points,0,List.of(1,2,3,4,0,8,9,6,7,10,11)));
        if(!filling)return expected;
        if(cells>0){
            expected.add(new Pass("levels",27*19,0,List.of(1,2,0,13)));
            expected.add(new Pass("cells",cells,0,List.of(1,2,0,13,14,11)));
        }
        expected.add(new Pass("blocks",256,0,List.of(1,2,0,11,14,12,11)));
        expected.add(new Pass("across",height*16,0,List.of(12,11)));
        return expected;
    }

    boolean stockProgramTextMatches(String generated){return source.equals(generated);}

    boolean stockSplineTextMatches(String generated){
        int columns=source.indexOf("kernel void columns("),at=source.indexOf("constant float cv0l[");
        return generated.isEmpty()?at<0:at>=0&&columns>=at&&source.substring(at,columns).equals(generated);
    }
    boolean stockCornerTextMatches(String generated){
        int at=source.indexOf("kernel void columns("),end=at<0?-1:source.indexOf("#define UPS ",at);
        return at>=0&&end>=at&&source.substring(at,end).equals(generated);
    }
    boolean stockAquiferFunctionMatches(String generated){
        int signature=generated.indexOf('{');
        if(signature<0)return false;
        int at=source.indexOf(generated.substring(0,signature+1));
        return at>=0&&at+generated.length()<source.length()&&source.startsWith(generated,at)&&source.charAt(at+generated.length())=='\n';
    }

    boolean stockBlockTextMatches(String generated) {
        int at=source.indexOf("float edge(global const float*g,");
        return at>=0&&source.substring(at).equals(generated);
    }

    NativeNoiseLayers.Bound bindStockNoise(NoiseTerrain owner) {
        if(constants.size()!=5)throw invalid("not a stock layer table");
        int permutations=constants.get(0).length,amps=constants.get(2).length;
        if(permutations%256!=0||amps%4!=0)throw invalid("partial layer table");
        int layers=permutations/256,tables=amps/4;
        if(constants.get(1).length!=Math.max(1,layers)*64||constants.get(3).length!=amps
                ||constants.get(4).length!=tables*16)throw invalid("layer table counts differ");
        verifyLayers(layers,tables);
        return owner.nativeNoiseLayers().bind(constants);
    }

    private void verifyLayers(int layers,int tableLayers) {
        byte[] permutations=constants.get(0);
        boolean[] seen=new boolean[256];
        var layer=little(constants.get(1));var amp=little(constants.get(2));
        var place=little(constants.get(3));var scale=little(constants.get(4));
        for(int i=0;i<layers;i++){
            Arrays.fill(seen,false);
            for(int k=0;k<256;k++){
                int v=Byte.toUnsignedInt(permutations[i*256+k]);
                if(seen[v])throw invalid("not a permutation");seen[v]=true;
            }
            // Last two raw f64 carriers in row zero are aquifer seed
            // integers, and must not be filtered as floating values.
            for(int k=0;k<6;k++)if(!Double.isFinite(layer.getDouble(i*64+k*8)))
                throw invalid("non-finite layer");
        }
        for(int k=0;k<tableLayers;k++){
            int i=place.getInt();
            if(i<0||i>=layers||amp.getInt()!=Float.floatToRawIntBits((float)layer.getDouble(i*64+32)))
                throw invalid("table binding does not name its layer amplitude");
            if(!Double.isFinite(scale.getDouble())||!Double.isFinite(scale.getDouble()))
                throw invalid("non-finite table scale");
        }
    }

    private static final class Reader {
        final ByteBuffer in;
        Reader(byte[] frame){in=little(frame);}
        int count(){
            if(in.remaining()<4)throw invalid("truncated word");
            int n=in.getInt();
            if(n<0)throw invalid("unsigned word outside offline bounds");
            return n;
        }
        int listCount(){
            int n=count();if(n>MAX_LIST||n>in.remaining()/4)throw invalid("list exceeds frame");
            return n;
        }
        byte[] bytes(){
            int n=count();if(n>in.remaining())throw invalid("truncated bytes");
            byte[] b=new byte[n];in.get(b);return b;
        }
        String text(){
            byte[] b=bytes();
            try{return StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(b)).toString();}
            catch(CharacterCodingException bad){throw invalid("non-UTF8 text");}
        }
        List<Integer> sizes(){
            int n=listCount();var a=new ArrayList<Integer>(n);
            for(int i=0;i<n;i++)a.add(count());return a;
        }
    }
    private static final class Writer {
        final ByteArrayOutputStream out=new ByteArrayOutputStream();
        void count(int n){out.write(n);out.write(n>>>8);out.write(n>>>16);out.write(n>>>24);}
        void bytes(byte[] b){count(b.length);out.writeBytes(b);}
        void text(String s){bytes(s.getBytes(StandardCharsets.UTF_8));}
        void sizes(List<Integer> values){count(values.size());for(int n:values)count(n);}
    }
}
