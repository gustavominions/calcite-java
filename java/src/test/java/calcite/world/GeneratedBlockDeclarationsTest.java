package calcite.world;

import calcite.wire.NbtCodec.*;
import java.nio.file.Files;
import java.util.*;
import static calcite.world.WorldChunk.Heightmap.*;

public final class GeneratedBlockDeclarationsTest {
    private static final VanillaWorldRegistries STOCK=VanillaWorldRegistries.v26_4_1();
    private static final int BASE=STOCK.blockStates().size();
    private static final IntArrayTag CUBE=new IntArrayTag(new int[]{0,0,0,16,16,16});
    public static void main(String[] args)throws Exception {
        var lamp=new GeneratedBlockDeclarations.Definition("test:lamp",tag(
                "template",new StringTag("redstone_lamp"),
                "properties",tag("mode",words("a","b"),"lit",new ListTag(1,List.of(new ByteTag((byte)1),new ByteTag((byte)0)))),
                "default",tag("lit",new ByteTag((byte)0)),
                "callbacks",words("random_tick","use"),"weathers",new StringTag("test:tarnished"),"item",new StringTag("test:lamp_item"),
                "collision",new ListTag(11,List.of(CUBE)),
                "turned",new IntArrayTag(new int[]{1,0,3,2}),
                "states",new ListTag(10,List.of(
                        tag("when",tag("mode",new StringTag("b")),"light",new IntTag(9),
                                "support",new ListTag(11,List.of(new IntArrayTag(new int[]{7,0,7,9,16,9})))),
                        tag("when",tag("lit",new ByteTag((byte)0),"mode",new StringTag("b")),"light",new IntTag(3),
                                "random_ticks",new ByteTag((byte)0),"replaceable",new ByteTag((byte)1),"collision",new ListTag(0,List.of()),
                                "solid",new ByteTag((byte)0)),
                        tag("when",tag("lit",new ByteTag((byte)1),"mode",new StringTag("b")),"light",new IntTag(12),"opacity",new IntTag(4)),
                        tag("when",tag("mode",new StringTag("not-a-value")),"light",new IntTag(6))))));
        var fluid=new GeneratedBlockDeclarations.Definition("test:fluid",tag("template",new StringTag("water"),
                "properties",tag("mode",words("wet","dry")),"states",new ListTag(10,List.of(
                        tag("when",tag("mode",new StringTag("dry")),"fluid",new StringTag("empty"))))));
        var crop=new GeneratedBlockDeclarations.Definition("test:crop",tag("template",new StringTag("wheat"),
                "properties",tag("age",words("+01","1","2"))));
        var fallback=new GeneratedBlockDeclarations.Definition("test:fallback",tag("template",new StringTag("test:unknown"),"air",new ByteTag((byte)1)));
        var built=GeneratedBlockDeclarations.bind(List.of(lamp,fluid,crop,fallback));
        var registry=built.registry();var codec=registry.stateCodec();
        eq(codec.size(),BASE+10);
        eq(codec.defaultState(codec.blockType("test:lamp")),BASE+2);
        eq(built.blockItems(),Map.of("test:lamp","test:lamp_item"));
        eq(built.callbacks().get("test:lamp"),12);eq(built.callbacks().get("test:crop"),0);
        int on=STOCK.blockStates().decode(state("minecraft:redstone_lamp","lit","true"));
        int off=STOCK.blockStates().decode(state("minecraft:redstone_lamp","lit","false"));
        int water=STOCK.blockStates().decode(new StringTag("minecraft:water"));
        int stone=STOCK.blockStates().decode(new StringTag("minecraft:stone"));
        int wheat=STOCK.blockStates().decode(new StringTag("minecraft:wheat"));
        eq(built.templates(),List.of(on,on,off,off,water,water,wheat,wheat+1,wheat+2,stone));
        for(int i=0;i<BASE;i++)eq(built.template(i),i);
        eq(List.of(registry.lighting().emission(BASE),registry.lighting().emission(BASE+1),
                registry.lighting().emission(BASE+2),registry.lighting().emission(BASE+3)),List.of(15,12,0,3));
        eq(registry.lighting().dampening(BASE+1),4);
        var facts=registry.properties();
        for(int i=0;i<3;i++){eq(facts.ticking(BASE+i),true);eq(facts.height(BASE+i,OCEAN_FLOOR.mask()),true);}
        eq(facts.ticking(BASE+3),false);eq(facts.height(BASE+3,OCEAN_FLOOR.mask()),false);
        eq(registry.shapeOverride(BASE).collision().fullBlock(),true);
        eq(registry.shapeOverride(BASE+1).collision().fullBlock(),true);
        eq(registry.shapeOverride(BASE+1).sturdy().full(),0);
        eq(registry.shapeOverride(BASE+1).sturdy().center(),3);
        eq(registry.shapeOverride(BASE+3).collision().empty(),true);
        eq(registry.shapeOverride(BASE+3).legacySolid(),false);
        eq(registry.shapeOverride(BASE+3).sturdy().center(),3); // inherited support despite collision override
        eq(facts.fluid(BASE+4),true);eq(facts.fluid(BASE+5),false);
        eq(facts.height(BASE+4,MOTION_BLOCKING.mask()),true);eq(facts.height(BASE+5,MOTION_BLOCKING.mask()),false);
        eq(facts.air(BASE+9),true);eq(codec.rotate(BASE,1),BASE+1);
        eq(codec.propertyValue(BASE+6,"age"),"+01");eq(built.template(BASE+6),wheat);
        eq(codec.propertyValue(BASE+7,"age"),"1");eq(built.template(BASE+7),wheat+1);

        var always=new GeneratedBlockDeclarations.Definition("test:always",tag("light",new IntTag(1),"states",new ListTag(10,List.of(
                tag("light",new IntTag(2)),tag("light",new IntTag(4))))));
        eq(GeneratedBlockDeclarations.bind(List.of(always)).registry().lighting().emission(BASE),4);
        rejects(()->GeneratedBlockDeclarations.bind(List.of(new GeneratedBlockDeclarations.Definition("test:bad",tag("light",new IntTag(16))))));
        rejects(()->GeneratedBlockDeclarations.bind(List.of(new GeneratedBlockDeclarations.Definition("test:bad",tag("collision",new ListTag(11,List.of(new IntArrayTag(new int[]{16,0,0,0,16,16}))))))));
        rejects(()->GeneratedBlockDeclarations.bind(List.of(new GeneratedBlockDeclarations.Definition("test:bad",tag("opacity",new IntTag(-1))))));
        rejects(()->GeneratedBlockDeclarations.bind(List.of(new GeneratedBlockDeclarations.Definition("test:bad",tag("states",new ListTag(10,List.of(tag("when",tag("missing",new StringTag("x"))))))))));
        rejects(()->GeneratedBlockDeclarations.bind(List.of(new GeneratedBlockDeclarations.Definition("test:bad",tag("states",new ListTag(10,List.of(tag("when",new StringTag("bad")))))))));
        rejects(()->GeneratedBlockDeclarations.bind(List.of(new GeneratedBlockDeclarations.Definition("test:bad",tag("callbacks",words("wrong"))))));
        try {GeneratedBlockDeclarations.bind(List.of(new GeneratedBlockDeclarations.Definition("test:bad",tag("conductor",new ByteTag((byte)1)))));
            throw new AssertionError("unbound conductor facts accepted");}catch(UnsupportedOperationException expected){}

        // Apply the actual registry to physical generation storage, not just declaration inspection.
        var section=ChunkSectionNbt.create(0);var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,codec.size(),BASE);
        for(int i=0;i<4096;i++)palette.set(i&15,i>>8,(i>>4)&15,BASE+i%10);
        section=section.withPalette(RuntimePalette.Kind.BLOCK_STATES,registry.names(),palette);
        var dir=Files.createTempDirectory("declared-block-overrides");var pos=new ChunkPos(0,-1);
        try {
            var doc=ChunkNbtDocument.createFull(pos,0).withSection(section);
            try(var file=AnvilRegionFile.open(dir,pos.regionX(),pos.regionZ(),true)){doc.writeTo(file,AnvilCompression.DEFLATE,15);}
            ChunkNbtDocument read;
            try(var file=AnvilRegionFile.openReadOnly(dir,pos.regionX(),pos.regionZ())){read=ChunkNbtDocument.readFrom(file,pos).orElseThrow();}
            var rebound=GeneratedBlockDeclarations.bind(List.of(crop,lamp,fallback,fluid));
            var saved=read.section(0).orElseThrow().palette(RuntimePalette.Kind.BLOCK_STATES,rebound.registry().names()).orElseThrow();
            for(int i=0;i<4096;i++){
                int old=BASE+i%10,newId=saved.get(i&15,i>>8,(i>>4)&15);
                eq(codec.encode(old),rebound.registry().stateCodec().encode(newId));
                eq(built.template(old),rebound.template(newId));
                eq(registry.lighting().emission(old),rebound.registry().lighting().emission(newId));
            }
        }finally{try(var paths=Files.walk(dir)){for(var path:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(path);}}
        System.out.println("declared block overrides: ten mixed-radix template states, order/shape/light/height flags, stock inheritance and 4096 physical reordered Anvil cells");
    }
    private static CompoundTag tag(Object... fields){var m=new LinkedHashMap<String,Tag>();for(int i=0;i<fields.length;i+=2)m.put((String)fields[i],(Tag)fields[i+1]);return new CompoundTag(m);}
    private static ListTag words(String... values){return new ListTag(8,Arrays.stream(values).map(v->(Tag)new StringTag(v)).toList());}
    private static CompoundTag state(String name,String prop,String value){return tag("id",new StringTag(name),"properties",tag(prop,new StringTag(value)));}
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static void rejects(Runnable action){try{action.run();}catch(IllegalArgumentException expected){return;}throw new AssertionError("invalid block declaration accepted");}
}
