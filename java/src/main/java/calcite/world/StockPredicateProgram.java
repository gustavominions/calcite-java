package calcite.world;

import calcite.world.FeatureRegion.Pos;
import java.util.ArrayList;
import java.util.Map;

/** Native FlatPred (compile_pred_rec / pred_eval_rec). Immutable postorder
 * opcode and operand columns, fixed registry block sets, and child indices.
 * -1 is the native "resume scalar" result, distinct from false. */
final class StockPredicateProgram {
    private static final int TRUE=0,BLOCK=1,REPLACEABLE=2,SOLID=3,INSIDE=4,HEIGHT=5,
            NOT=6,ALL=7,ANY=8,VOLUME=9,BELOW=10,FLUID=11;
    private static final WorldChunk.Heightmap[] HEIGHTMAPS=WorldChunk.Heightmap.values();
    private final FeatureFacts facts;
    private final CarverProviders.Bounds bounds;
    private final byte[] ops;
    private final int[] dx,dy,dz,a,b,c,d,kids;
    private final long[][] sets;
    private final int root;

    private record Node(int op,int dx,int dy,int dz,int a,int b,int c,int d){}
    private record Anchor(int kind,int value){}
    private record Range(Integer min,Integer max){}
    private static final class Read {
        final FeatureFacts facts;
        final ArrayList<Node> nodes=new ArrayList<>();
        final ArrayList<Integer> children=new ArrayList<>();
        final ArrayList<long[]> sets=new ArrayList<>();
        Read(FeatureFacts facts){this.facts=facts;}
        int add(int op,int dx,int dy,int dz,int a,int b,int c,int d){
            int id=nodes.size();nodes.add(new Node(op,dx,dy,dz,a,b,c,d));return id;
        }
        int leaf(int op,FeaturePredicates.Offset off){return add(op,off.x(),off.y(),off.z(),0,0,0,0);}
        int compile(Object raw,int depth){
            if(depth>48)return -1;
            var m=SurfaceAssets.map(raw);
            String type=ClimateRouter.qualified(SurfaceAssets.text(m.get("type")));
            // This is called after the existing stock reader succeeded, not
            // another public or selected/custom predicate codec.
            return switch(type){
                case "minecraft:true","minecraft:unobstructed" -> add(TRUE,0,0,0,0,0,0,0);
                case "minecraft:matching_blocks","minecraft:matching_block_tag" -> {
                    var offset=offset(m);
                    var words=facts.stockBlockWords(type.endsWith("_tag")?"#"+SurfaceAssets.text(m.get("tag")):m.get("blocks"));
                    int si=sets.size();sets.add(words);
                    int nz=0,index=0;long word=0;
                    for(int wi=0;wi<words.length;wi++)if(words[wi]!=0){nz++;index=wi;word=words[wi];if(nz>=2)break;}
                    yield add(BLOCK,offset.x(),offset.y(),offset.z(),si,
                            nz==1?(int)word:0,nz==0?-2:nz==1?index:-1,nz==1?(int)(word>>>32):0);
                }
                case "minecraft:replaceable" -> leaf(REPLACEABLE,offset(m));
                case "minecraft:solid" -> leaf(SOLID,offset(m));
                case "minecraft:inside_world_bounds" -> add(INSIDE,0,offset(m).y(),0,0,0,0,0);
                case "minecraft:height_range" -> {
                    var lo=anchor(m.get("min_inclusive"));var hi=anchor(m.get("max_inclusive"));
                    yield lo==null||hi==null?-1:add(HEIGHT,lo.kind,lo.value,hi.kind,hi.value,0,0,0);
                }
                case "minecraft:not" -> {
                    int child=compile(m.get("predicate"),depth+1);
                    yield child<0?-1:add(NOT,0,0,0,child,0,0,0);
                }
                case "minecraft:all_of","minecraft:any_of" -> {
                    var items=ClimateRouter.list(m.get("predicates"));
                    int[] ch=new int[items.size()];boolean ok=true;
                    for(int i=0;i<ch.length;i++){ch[i]=compile(items.get(i),depth+1);if(ch[i]<0){ok=false;break;}}
                    if(!ok)yield -1;
                    int off=children.size();for(int index:ch)children.add(index);
                    yield add(type.endsWith("all_of")?ALL:ANY,0,0,0,off,ch.length,0,0);
                }
                case "minecraft:volume_match" -> {
                    var lo=FeaturePredicates.vec(m.get("min"));var hi=FeaturePredicates.vec(m.get("max"));
                    if(lo.x()>hi.x()||lo.y()>hi.y()||lo.z()>hi.z())yield -1;
                    int child=compile(m.get("match"),depth+1);
                    yield child<0?-1:add(VOLUME,lo.x(),lo.y(),lo.z(),hi.x(),hi.y(),hi.z(),child);
                }
                case "minecraft:below_heightmap" -> add(BELOW,0,0,0,
                        FeaturePredicates.heightmap(m.get("heightmap")).ordinal(),0,0,0);
                case "minecraft:matching_fluids" -> fluid(m);
                default -> -1;
            };
        }
        private int fluid(Map<?,?> m){
            int mask=0;
            for(String name:facts.resolve("fluid",m.get("fluids"))){
                int id=switch(name){
                    case "minecraft:empty" -> 0;
                    case "minecraft:water" -> 1;
                    case "minecraft:lava" -> 2;
                    default -> -1;
                };
                if(id<0)return -1;
                mask|=1<<id;
            }
            var properties=m.get("state")!=null?SurfaceAssets.map(m.get("state")):Map.of();
            int flags=properties.isEmpty()?0:2,min=0,max=0;
            for(var prop:properties.entrySet()){
                String key=SurfaceAssets.text(prop.getKey());
                switch(key){
                    case "source" -> {
                        var range=range(prop.getValue(),true);
                        if(range==null){flags|=1;break;}
                        boolean flowing=!Integer.valueOf(1).equals(range.min),still=!Integer.valueOf(0).equals(range.max);
                        if(!flowing&&!still)flags|=1;
                        else if(!flowing)flags|=4|8;
                        else if(!still)flags|=4;
                    }
                    case "level" -> {
                        var range=range(prop.getValue(),false);
                        if(range==null){flags|=1;break;}
                        if(range.min!=null){flags|=16;min=range.min;}
                        if(range.max!=null){flags|=32;max=range.max;}
                    }
                    default -> flags|=1;
                }
            }
            var off=offset(m);
            return add(FLUID,off.x(),off.y(),off.z(),mask,flags,min,max);
        }
    }
    private StockPredicateProgram(FeatureFacts facts,CarverProviders.Bounds bounds,Read read,int root){
        this.facts=facts;this.bounds=bounds;this.root=root;
        int size=read.nodes.size();
        ops=new byte[size];dx=new int[size];dy=new int[size];dz=new int[size];
        a=new int[size];b=new int[size];c=new int[size];d=new int[size];
        for(int i=0;i<size;i++){
            var n=read.nodes.get(i);ops[i]=(byte)n.op;dx[i]=n.dx;dy[i]=n.dy;dz[i]=n.dz;
            a[i]=n.a;b[i]=n.b;c[i]=n.c;d[i]=n.d;
        }
        kids=read.children.isEmpty()?new int[]{0}:read.children.stream().mapToInt(Integer::intValue).toArray();
        sets=read.sets.toArray(long[][]::new);
    }
    static StockPredicateProgram compile(FeatureFacts facts,CarverProviders.Bounds bounds,Object raw){
        var read=new Read(facts);
        int root=raw==null?read.add(TRUE,0,0,0,0,0,0,0):read.compile(raw,0);
        return root<0?null:new StockPredicateProgram(facts,bounds,read,root);
    }
    private static FeaturePredicates.Offset offset(Map<?,?> raw){
        return raw.containsKey("offset")?FeaturePredicates.vec(raw.get("offset")):new FeaturePredicates.Offset(0,0,0);
    }
    private static Anchor part(Map<?,?> raw,String key,int kind){
        Object value=raw.get(key);
        if(!(value instanceof Number n))return null;
        int i=n.intValue();
        return n.doubleValue()!=i||i< -2032||i>2031?null:new Anchor(kind,i);
    }
    private static Anchor xor(Anchor a,Anchor b){return a==null?b:b==null?a:null;}
    private static Anchor anchor(Object raw){
        var m=SurfaceAssets.map(raw);
        return xor(part(m,"absolute",0),xor(part(m,"above_bottom",1),
                xor(part(m,"below_top",2),part(m,"relative_to_sea_level",3))));
    }
    private static Integer fluidName(String text,boolean source){
        if(source)return switch(text){case "true" -> 1;case "false" -> 0;default -> null;};
        try{int value=Integer.parseInt(text);return value>=1&&value<=8?value:null;}
        catch(NumberFormatException invalid){return null;}
    }
    private static Range range(Object raw,boolean source){
        if(raw instanceof String s){var only=fluidName(s,source);return only==null?null:new Range(only,only);}
        var map=SurfaceAssets.map(raw);
        Integer lo=map.containsKey("min")?fluidName(SurfaceAssets.text(map.get("min")),source):null;
        Integer hi=map.containsKey("max")?fluidName(SurfaceAssets.text(map.get("max")),source):null;
        if(map.containsKey("min")&&lo==null||map.containsKey("max")&&hi==null)return null;
        return new Range(lo,hi);
    }

    int root(){return root;}
    int size(){return ops.length;}
    int[] node(int i){return new int[]{ops[i],dx[i],dy[i],dz[i],a[i],b[i],c[i],d[i]};}
    int[] children(){return kids.clone();}
    int setCount(){return sets.length;}
    long[] words(int i){return sets[i].clone();}

    int test(FeatureRegion w,int x,int y,int z){
        if(w.facts()!=facts||!w.stockPredicateEligible())return -1;
        return eval(w,root,x,y,z);
    }
    private int resolveAnchor(int kind,int value){
        return switch(kind){
            case 0 -> value;
            case 1 -> bounds.minY()+value;
            case 2 -> bounds.minY()+bounds.height()-1-value;
            case 3 -> bounds.sea()+value;
            default -> throw new AssertionError("native predicate anchor");
        };
    }
    private static int readState(FeatureRegion w,int x,int y,int z){
        var col=w.stockPredicateColumn(x,z);
        if(col==null)return -1;
        int sy=y-col.level.minY();
        if(sy<0||sy>=col.level.height())return FeatureRegion.VOID;
        if(col.nonAir[sy>>4]==0)return FeatureRegion.AIR;
        return col.presentBlock((sy<<8)|((z&15)<<4)|(x&15));
    }
    private int eval(FeatureRegion w,int i,int x,int y,int z){
        int op=ops[i];
        switch(op){
            case TRUE -> {return 1;}
            case BLOCK,REPLACEABLE,SOLID,FLUID -> {
                int state=readState(w,x+dx[i],y+dy[i],z+dz[i]);
                if(state<0)return -1;
                if(op==REPLACEABLE)return facts.replaceable(state)?1:0;
                if(op==SOLID)return facts.solid(state)?1:0;
                if(op==BLOCK){
                    int word=c[i],block=FeatureFacts.blockId(state);
                    if(word==-2)return 0;
                    if(word>=0){
                        if((block>>>6)!=word)return 0;
                        long mask=Integer.toUnsignedLong(b[i])|((long)d[i]<<32);
                        return (mask&(1L<<(block&63)))!=0?1:0;
                    }
                    var words=sets[a[i]];int at=block>>>6;
                    return at<words.length&&(words[at]&(1L<<(block&63)))!=0?1:0;
                }
                int packed=facts.packedFluid(state),fluid=(packed>>>4)&7,flags=b[i],amount=packed&15;
                if((a[i]&(1<<fluid))==0||(flags&1)!=0||(flags&2)!=0&&fluid==0)return 0;
                if((flags&4)!=0&&((packed&128)!=0)!=((flags&8)!=0))return 0;
                if((flags&16)!=0&&amount<c[i]||(flags&32)!=0&&amount>d[i])return 0;
                return 1;
            }
            case INSIDE -> {return w.outside(y+dy[i])?0:1;}
            case HEIGHT -> {return y>=resolveAnchor(dx[i],dy[i])&&y<=resolveAnchor(dz[i],a[i])?1:0;}
            case NOT -> {
                int result=eval(w,a[i],x,y,z);return result<0?-1:1-result;
            }
            case ALL,ANY -> {
                boolean all=op==ALL;
                for(int n=a[i],end=n+b[i];n<end;n++){
                    int result=eval(w,kids[n],x,y,z);
                    if(result<0)return -1;
                    if((result==1)!=all)return result;
                }
                return all?1:0;
            }
            case VOLUME -> {
                for(int ox=dx[i];ox<=a[i];ox++)for(int oz=dz[i];oz<=c[i];oz++)
                    for(int oy=dy[i];oy<=b[i];oy++){
                        int result=eval(w,d[i],x+ox,y+oy,z+oz);
                        if(result<=0)return result;
                    }
                return 1;
            }
            case BELOW -> {
                var col=w.stockPredicateColumn(x,z);
                return col==null?-1:y<col.peek(HEIGHTMAPS[a[i]],x,z)?1:0;
            }
            default -> throw new AssertionError("native predicate opcode");
        }
    }

    record ScanResult(int status,Pos match){}
    /** The native flat environment scan, using both compiled predicate
     * roots. Any unsupported read abandons the entire scan for the existing
     * scalar owner; no half scan can leak a position. */
    static ScanResult scan(FeatureRegion w,int x,int y,int z,int direction,int count,
                           StockPredicateProgram target,StockPredicateProgram allowed){
        if(w.facts()!=target.facts||w.facts()!=allowed.facts||!w.stockPredicateEligible())return new ScanResult(-1,null);
        int pass=allowed.eval(w,allowed.root,x,y,z);
        if(pass<=0)return new ScanResult(pass,null);
        int at=y;
        for(int k=0;k<count;k++){
            int found=target.eval(w,target.root,x,at,z);
            if(found!=0)return new ScanResult(found,found>0?new Pos(x,at,z):null);
            at+=direction;
            if(w.outside(at))return new ScanResult(0,null);
            pass=allowed.eval(w,allowed.root,x,at,z);
            if(pass<0)return new ScanResult(-1,null);
            if(pass==0)break;
        }
        int found=target.eval(w,target.root,x,at,z);
        return new ScanResult(found,found>0?new Pos(x,at,z):null);
    }
}
