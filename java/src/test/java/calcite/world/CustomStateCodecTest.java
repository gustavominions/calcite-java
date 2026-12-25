package calcite.world;

import calcite.wire.NbtCodec.*;
import java.nio.file.Files;
import java.util.*;
import java.util.stream.IntStream;

/** Native state-schema behavior using authored mixed-radix offsets and the pinned stock schema. */
public final class CustomStateCodecTest {
    private static final VanillaWorldRegistries STOCK=VanillaWorldRegistries.v26_4_1();
    private static final int BASE=STOCK.blockStates().size();
    private static final int TYPES=STOCK.blockTypeCount();
    private static final ChunkProperties.CustomState SOLID=new ChunkProperties.CustomState(false,false,false,false,true);

    public static void main(String[] args)throws Exception {
        var north=new StringTag("north");
        var front=new GeneratedStateCodec.Schema("test:front",
                Map.of("stage",List.of("0","1"),"facing",List.of("north","east","south","west")),
                Map.of("facing","south"),List.of(2,3,4,5,6,7,0,1),
                List.of(4,5,2,3,0,1,6,7),List.of(0,1,6,7,4,5,2,3));
        var reverse=new GeneratedStateCodec.Schema("test:reverse",
                Map.of("facing",List.of("west","south","east","north"),"stage",List.of("0","1","2")),
                Map.of("stage","2"));
        var partial=new GeneratedStateCodec.Schema("test:partial",
                Map.of("facing",List.of("north","east","south","up")),Map.of("facing","north"));
        var bool=GeneratedStateCodec.Schema.fromDefinition("test:bool",new CompoundTag(Map.of(
                "properties",new CompoundTag(Map.of("lit",new ListTag(1,List.of(new ByteTag((byte)1),new ByteTag((byte)0))),
                        "grade",new ListTag(3,List.of(new IntTag(-3),new IntTag(-2),new IntTag(-1))))),
                "default",new CompoundTag(Map.of("lit",new ByteTag((byte)0),"grade",new IntTag(-1))),
                "turned",new IntArrayTag(new int[]{1,1,3,3,5,5}),
                "left_right",new ListTag(5,List.of(new FloatTag(5.9f),new FloatTag(4.9f),new FloatTag(3.9f),
                        new FloatTag(2.9f),new FloatTag(1.9f),new FloatTag(0.9f))))));
        var c=GeneratedStateCodec.withBlocks(List.of(front,reverse,partial,bool));
        eq(c.size(),BASE+8+12+4+6);
        eq(c.firstState(TYPES),BASE);
        eq(c.blockType(BASE),TYPES);
        eq(c.blockType("test:reverse"),TYPES+1);
        eq(c.defaultState(TYPES),BASE+4);
        eq(c.encode(BASE+4),new StringTag("test:front"));
        eq(c.commandText(BASE+7),"test:front[facing=west,stage=1]");
        eq(c.decode(state("test:front",Map.of("stage",new StringTag("+01")))),BASE+5);
        eq(c.decode(state("test:front",Map.of("facing",new IntTag(1),"unknown",north))),BASE+4);
        eq(c.decode(state("test:front",Map.of("facing",new StringTag("nope")))),BASE+4);
        eq(c.withProperty(BASE,"facing","nope"),-1);
        eq(c.withProperty(BASE,"missing","west"),-1);
        eq(c.withProperty(BASE,"stage","+01"),BASE+1);
        eq(c.propertyValue(BASE+5,"facing"),"south");
        eq(c.propertyValue(BASE+5,"stage"),"1");

        for(int i=0;i<8;i++) {
            for(int t=0;t<4;t++)eq(c.rotate(BASE+i,t),BASE+(i+2*t)%8);
            eq(c.mirror(BASE+i,1),BASE+List.of(4,5,2,3,0,1,6,7).get(i));
            eq(c.mirror(BASE+i,2),BASE+List.of(0,1,6,7,4,5,2,3).get(i));
            eq(c.mirror(BASE+i,0),BASE+i);
        }
        eq(c.rotate(BASE+8,3),BASE+8);
        eq(c.mirror(BASE+8,1),BASE+8);
        int b=c.firstState(TYPES+3);
        eq(c.defaultState(TYPES+3),b+5);
        eq(c.commandText(b+5),"test:bool[grade=-1,lit=false]");
        eq(c.rotate(b,3),b+1); // Native validates offsets, not whether all transforms are bijections.
        eq(c.mirror(b+4,1),b+1);
        eq(c.mirror(b+4,2),b+4);
        eq(c.copyProperties(BASE+10,BASE+5),BASE+13); // south mapped by name; incompatible stage unchanged
        eq(c.copyProperties(BASE+20,BASE+5),BASE+20); // same-size but different facing value set
        eq(c.copyProperties(BASE+1,BASE+13),BASE+5);
        eq(c.copyProperties(BASE+5,BASE+7),BASE+7);
        int stairs=STOCK.blockStates().decode(state("minecraft:oak_stairs",Map.of("facing",new StringTag("east"))));
        eq(c.copyProperties(BASE+1,stairs),BASE+3);
        eq(c.propertyValue(c.copyProperties(stairs,BASE+7),"facing"),"west");
        int wheat=STOCK.blockStates().decode(state("minecraft:wheat",Map.of("age",new StringTag("2"))));
        int beetroot=STOCK.blockStates().decode(new StringTag("minecraft:beetroots"));
        eq(c.copyProperties(beetroot,wheat),beetroot); // stock properties are distinct IDs despite matching name/value.
        eq(FeatureFacts.copyProperties(beetroot,wheat),beetroot);

        long transformComparisons=0;
        for(int id=0;id<c.size();id++) {
            eq(c.decode(c.encode(id)),id);
            eq(c.decode(c.encodeFull(id)),id);
            if(id>=BASE)continue;
            eq(c.encode(id),STOCK.blockStates().encode(id));
            eq(c.commandText(id),STOCK.commandText(id));
            for(int t=0;t<4;t++) {
                eq(c.rotate(id,t),StockBlockTransforms.rotate(id,t));transformComparisons++;
            }
            for(int m=0;m<3;m++) {
                eq(c.mirror(id,m),StockBlockTransforms.mirror(id,m));transformComparisons++;
            }
        }

        refuses(()->GeneratedStateCodec.withBlocks(List.of(front,front)));
        refuses(()->GeneratedStateCodec.withBlocks(List.of(new GeneratedStateCodec.Schema("minecraft:air",Map.of(),Map.of()))));
        refuses(()->GeneratedStateCodec.withBlocks(List.of(new GeneratedStateCodec.Schema("test:bad",Map.of("bad key",List.of("x")),Map.of()))));
        refuses(()->GeneratedStateCodec.withBlocks(List.of(new GeneratedStateCodec.Schema("test:bad",Map.of("bad",List.of()),Map.of()))));
        refuses(()->GeneratedStateCodec.withBlocks(List.of(new GeneratedStateCodec.Schema("test:bad",Map.of("bad",List.of("x","x")),Map.of()))));
        refuses(()->GeneratedStateCodec.withBlocks(List.of(new GeneratedStateCodec.Schema("test:bad",Map.of("bad",List.of("x")),Map.of("other","x")))));
        refuses(()->GeneratedStateCodec.withBlocks(List.of(new GeneratedStateCodec.Schema("test:bad",Map.of("bad",List.of("0","1")),Map.of("bad","+1")))));
        refuses(()->GeneratedStateCodec.withBlocks(List.of(new GeneratedStateCodec.Schema("test:bad",Map.of("bad",List.of("2147483647","2147483648")),Map.of()))));
        var over=IntStream.range(0,257).mapToObj(Integer::toString).toList();
        refuses(()->GeneratedStateCodec.withBlocks(List.of(new GeneratedStateCodec.Schema("test:bad",Map.of("a",over,"b",over),Map.of()))));
        refuses(()->GeneratedStateCodec.withBlocks(List.of(new GeneratedStateCodec.Schema("test:bad",Map.of(),Map.of(),List.of(),null,null))));
        refuses(()->GeneratedStateCodec.withBlocks(List.of(new GeneratedStateCodec.Schema("test:bad",Map.of(),Map.of(),null,List.of(-1),null))));
        refuses(()->GeneratedStateCodec.withBlocks(List.of(new GeneratedStateCodec.Schema("test:bad",Map.of(),Map.of(),null,null,List.of(1)))));
        refuses(()->c.rotate(BASE,4));refuses(()->c.mirror(BASE,-1));
        refuses(()->c.decode(new StringTag("test:absent")));
        refuses(()->GeneratedStateCodec.Schema.fromDefinition("test:bad",new CompoundTag(Map.of("turned",new StringTag("one")))));

        // An admitted 32768-state block crosses 65535 at the stock prefix. Reordered schema
        // and changed value ordering after reopen must resolve durable names, not old IDs.
        var grades=IntStream.range(0,32768).mapToObj(Integer::toString).toList();
        var wide=new GeneratedStateCodec.Schema("test:wide",Map.of("grade",grades),Map.of("grade","10"));
        var stockRows=rows(front,GeneratedStateCodec.withBlocks(List.of(front)),TYPES);
        var wideRows=rows(wide,GeneratedStateCodec.withBlocks(List.of(wide)),TYPES);
        var reg=GeneratedBlockRegistry.withDeclaredBlocks(List.of(stockRows,wideRows));
        var rc=reg.stateCodec();int last=rc.size()-1;
        if(last<=65535||reg.properties().stateCount()!=rc.size())throw new AssertionError("wide registry");
        eq(reg.lighting().emission(last),0);
        eq(reg.shapeOverride(BASE).collision().empty(),false);
        eq(reg.shapeOverride(BASE).sturdy().full(),63);
        eq(reg.shapeOverride(BASE).legacySolid(),true);
        eq(rc.propertyValue(last,"grade"),"32767");
        eq(rc.rotate(last,1),last);
        eq(reg.names().decode(rc.encode(last)),last);
        var malformed=new ArrayList<>(stockRows.states());Collections.swap(malformed,0,1);
        refuses(()->GeneratedBlockRegistry.withDeclaredBlocks(List.of(new GeneratedBlockRegistry.DeclaredBlock(front,malformed))));
        var manual=GeneratedBlockRegistry.withAppendedStates(List.of(new GeneratedBlockRegistry.State(new StringTag("test:manual"),SOLID)));
        try { manual.stateCodec();throw new AssertionError("opaque rows should not invent a schema"); }
        catch(IllegalStateException expected) {}
        var pos=new ChunkPos(-1,2);
        var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,rc.size(),last);
        for(int y=0;y<16;y++)for(int z=0;z<16;z++)for(int x=0;x<16;x++)
            palette.set(x,y,z,last-((x+16*z+256*y)%301));
        var section=ChunkSectionNbt.create(0).withPalette(RuntimePalette.Kind.BLOCK_STATES,reg.names(),palette);
        var doc=ChunkNbtDocument.createFull(pos,0).withSection(section);
        var dir=Files.createTempDirectory("declared-state-anvil");
        try {
            try(var file=AnvilRegionFile.open(dir,pos.regionX(),pos.regionZ(),true)){doc.writeTo(file,AnvilCompression.DEFLATE,12);}
            ChunkNbtDocument read;
            try(var file=AnvilRegionFile.openReadOnly(dir,pos.regionX(),pos.regionZ())){read=ChunkNbtDocument.readFrom(file,pos).orElseThrow();}
            var reversed=new ArrayList<>(grades);Collections.reverse(reversed);
            var newWide=new GeneratedStateCodec.Schema("test:wide",Map.of("grade",reversed),Map.of("grade","10"));
            var rebound=GeneratedBlockRegistry.withDeclaredBlocks(List.of(
                    rows(newWide,GeneratedStateCodec.withBlocks(List.of(newWide)),TYPES),stockRows));
            var loaded=read.section(0).orElseThrow().palette(RuntimePalette.Kind.BLOCK_STATES,rebound.names()).orElseThrow();
            for(int y=0;y<16;y++)for(int z=0;z<16;z++)for(int x=0;x<16;x++)
                eq(rebound.stateCodec().propertyValue(loaded.get(x,y,z),"grade"),
                        Integer.toString(32767-(x+16*z+256*y)%301));
            refuses(()->read.section(0).orElseThrow().palette(RuntimePalette.Kind.BLOCK_STATES,GeneratedBlockRegistry.stock().names()));
        } finally {try(var files=Files.walk(dir)){for(var path:files.sorted(Comparator.reverseOrder()).toList())Files.delete(path);}}
        System.out.printf("declared state codec: %,d stock and %d custom round trips, %,d stock transforms, 4096 reordered Anvil cells%n",BASE,c.size()-BASE,transformComparisons);
    }

    private static GeneratedBlockRegistry.DeclaredBlock rows(GeneratedStateCodec.Schema schema,GeneratedStateCodec c,int type) {
        var rows=new ArrayList<GeneratedBlockRegistry.State>();
        int stone=STOCK.blockStates().decode(new StringTag("minecraft:stone"));
        var settings=new GeneratedBlockRegistry.TemplateSettings(null,null,null,null,null,null,null,null,0,false,false);
        if(schema.name().equals("test:front"))settings=new GeneratedBlockRegistry.TemplateSettings(null,null,null,true,null,
                List.of(new CustomBlockShape.Box(0,0,0,1,1,1)),null,null,0,false,false);
        for(int i=0;i<c.stateCount(type);i++)rows.add(GeneratedBlockRegistry.State.fromTemplate(c.encode(c.firstState(type)+i),stone,settings));
        return new GeneratedBlockRegistry.DeclaredBlock(schema,rows);
    }
    private static CompoundTag state(String name,Map<String,Tag> values) {
        return new CompoundTag(Map.of("id",new StringTag(name),"properties",new CompoundTag(values)));
    }
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static void refuses(Runnable action){
        try{action.run();}catch(IllegalArgumentException expected){return;}
        throw new AssertionError("invalid declaration/lookup accepted");
    }
}
