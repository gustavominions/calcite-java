package calcite.world;

import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.StringTag;
import calcite.wire.NbtCodec.Tag;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import static calcite.world.WorldChunk.Heightmap.*;

/** Source-equivalent native plugin_registries shape/heightmap cases, applied to the
 * currently supported detached generation registry and physical Anvil save/reopen. */
public final class CustomStateTemplateFactsTest {
    private static final CustomBlockShape.Box CUBE=box(0,0,0,16,16,16);
    public static void main(String[] args) throws Exception {
        var stock=GeneratedBlockRegistry.stock();
        int first=stock.names().size();
        int stone=SurfaceAssets.state("minecraft:stone"),water=SurfaceAssets.state("minecraft:water"),
                air=SurfaceAssets.state("minecraft:air");
        var states=new ArrayList<GeneratedBlockRegistry.State>();
        states.add(row("gate",stone,null,null,null,null,null,List.of(CUBE),null,null,null,false,false));
        states.add(row("open_gate",stone,null,null,null,null,null,List.of(),null,null,null,false,false));
        states.add(row("brine",water,null,null,null,null,null,null,null,null,null,false,false));
        states.add(row("lamp",stone,null,null,null,null,null,null,null,null,7,false,false));
        states.add(row("outside",stone,null,null,null,null,null,List.of(box(0,16,0,16,32,16),box(0,-16,0,16,0,16)),null,null,null,false,false));
        states.add(row("carpet",stone,null,null,null,false,null,List.of(box(0,0,0,16,1,16)),null,null,null,false,false));
        states.add(row("banner",stone,null,null,null,true,null,List.of(),null,null,null,false,false));
        states.add(row("tunnel",stone,null,null,null,null,null,List.of(box(0,-5,0,16,16,16)),null,null,null,false,false));
        states.add(row("wet",stone,null,null,true,null,true,List.of(CUBE),null,2,3,false,true));
        states.add(row("dry_brine",water,null,false,false,null,null,null,null,null,null,true,true));
        states.add(row("support_override",stone,null,null,null,null,null,List.of(CUBE),List.of(box(7,0,7,9,16,9)),null,null,false,false));
        states.add(row("replaceable_solid",stone,null,null,null,true,true,List.of(),List.of(),null,null,false,false));
        var reg=GeneratedBlockRegistry.withAppendedStates(states);
        var p=reg.properties();
        // Native assertions from src/test/plugin_registries.calx; explicit solid before collision.
        for(var kind:List.of(OCEAN_FLOOR_WG,OCEAN_FLOOR,MOTION_BLOCKING,MOTION_BLOCKING_NO_LEAVES)){
            require(p.height(first,kind.mask()),"closed gate blocks");
            require(!p.height(first+1,kind.mask()),"open gate does not");
            require(!p.height(first+5,kind.mask()),"carpet lets rain in");
            require(p.height(first+6,kind.mask()),"banner blocks");
            require(p.height(first+11,kind.mask()),"explicit solid even if replaceable");
        }
        require(p.height(first+2,MOTION_BLOCKING.mask())&&!p.height(first+2,OCEAN_FLOOR.mask()),"fluid motion only");
        require(reg.lighting().emission(first+3)==7,"lamp no-properties override");
        var outside=reg.shapeOverride(first+4);
        require(!outside.sturdy().full(0)&&!outside.sturdy().full(1),"outside boxes don't cover face planes");
        var tunnel=reg.shapeOverride(first+7);
        require(tunnel.sturdy().full(1)&&!tunnel.sturdy().full(2)&&tunnel.sturdy().center(2)&&!tunnel.collision().fullBlock(),"extended side is not full but holds center");
        require(tunnel.collision().large()&&tunnel.collision().topAny(),"tunnel reaches out and top");
        require(p.fluid(first+8)&&!p.tickingFluid(first+8)&&p.ticking(first+8),"explicit fluid + weather random ticks");
        require(!p.fluid(first+9)&&!p.tickingFluid(first+9)&&!p.ticking(first+9),"explicit false overrides inherited and weather/callback");
        require(reg.lighting().dampening(first+8)==2&&reg.lighting().emission(first+8)==3,"scalar light override");
        var distinct=reg.shapeOverride(first+10);
        require(distinct.collision().fullBlock()&&distinct.sturdy().full()==0&&distinct.sturdy().center()==3&&distinct.sturdy().rigid()==0,
                "support override doesn't substitute collision");
        require(reg.shapeOverride(first+11).collision().empty()&&reg.shapeOverride(first+11).legacySolid(),"solid override of empty shape");
        require(reg.shapeOverride(stone)==null,"stock metadata absent");
        // Native geometric union tests: halves, a ring, gaps at epsilon boundary, degenerate/outside.
        var two=CustomBlockShape.derive(List.of(box(0,0,0,8,16,16),box(8,0,0,16,16,16)),null,null);
        require(two.collision().fullBlock()&&two.sturdy().full()==63&&two.sturdy().center()==63&&two.sturdy().rigid()==63,"full union");
        var ring=CustomBlockShape.derive(List.of(box(0,0,0,2,16,16),box(14,0,0,16,16,16),
                box(2,0,0,14,16,2),box(2,0,14,14,16,16)),null,null);
        require(ring.sturdy().rigid(1)&&!ring.sturdy().center(1)&&!ring.sturdy().full(1),"rigid ring");
        var near=CustomBlockShape.derive(List.of(new CustomBlockShape.Box(0,0,0,.5,1,1),
                new CustomBlockShape.Box(.50000005,0,0,1,1,1)),null,null);
        var gap=CustomBlockShape.derive(List.of(new CustomBlockShape.Box(0,0,0,.5,1,1),
                new CustomBlockShape.Box(.500001,0,0,1,1,1)),null,null);
        require(near.sturdy().full(1)&&!gap.sturdy().full(1),"epsilon merge exact");
        require(CustomBlockShape.derive(List.of(box(7,0,7,7,16,9)),null,null).sturdy().full()==0,"degenerate plane");
        require(CustomBlockShape.derive(null,null,null).collision()==null,"inherited absent shape");
        require(CustomBlockShape.derive(null,List.of(),null).sturdy().full()==0,"explicit support empty");
        // Whole stock table inheritance, including leaves: native custom heightmap row uses
        // its resolved motion flag for both regular and no-leaves custom masks.
        for(int id=0;id<first;id++){
            var s=GeneratedBlockRegistry.State.fromTemplate(new StringTag("test:dummy"),id,GeneratedBlockRegistry.TemplateSettings.inherited());
            require(s.facts().air()==stock.properties().air(id)&&s.facts().ticking()==stock.properties().ticking(id)
                    &&s.facts().fluid()==stock.properties().fluid(id)&&s.facts().tickingFluid()==stock.properties().tickingFluid(id)
                    &&s.facts().blocksMotion()==stock.properties().height(id,OCEAN_FLOOR.mask()),"template "+id);
        }

        // A real detached column, including mixed custom states from FeatureRegion editing.
        var level=new NoiseTerrain.Level(-16,16);var pos=new ChunkPos(-1,2);
        var base=FlatTerrain.registeredColumn(level,new int[]{first},p);
        var region=new FeatureRegion.Chunk(base);
        var quarts=new RuntimePalette(RuntimePalette.Kind.NOISE_BIOMES,p.biomeCount(),p.plainsBiome());
        var neighbors=new java.util.HashMap<ChunkPos,List<RuntimePalette>>();
        for(var n:FeatureDependencyPlan.window(pos,1))neighbors.put(n,List.of(quarts));
        for(int i=0;i<states.size();i++)region.store(new FeatureRegion.Pos(i, -15, 0),first+i);
        var h=FeatureRegion.handoff(pos,region,42,neighbors).terrain();
        var col=h.column();col.primeHeightmaps(EnumSet.allOf(WorldChunk.Heightmap.class));
        require(col.height(OCEAN_FLOOR,0,0)==-14&&col.height(OCEAN_FLOOR,1,0)==-15
                &&col.height(OCEAN_FLOOR,5,0)==-15&&col.height(OCEAN_FLOOR,6,0)==-14,"actual column heights");
        require(col.height(WORLD_SURFACE,1,0)==-14&&col.height(MOTION_BLOCKING,2,0)==-14,"open and wet surfaces");
        var counts=col.counts(0);
        int ticks=0,fluids=0,fluidTicks=0;
        for(int i=0;i<states.size();i++){if(p.ticking(first+i))ticks++;if(p.fluid(first+i))fluids++;if(p.tickingFluid(first+i))fluidTicks++;}
        require(counts.equals(new WorldChunk.Counts(256+states.size(),ticks,fluids,fluidTicks)),"actual section counts "+counts);
        var doc=ChunkNbtDocument.createFull(pos,-1).withSection(h.storageSection(-1,reg,true));
        var dir=Files.createTempDirectory("custom-template-facts");
        try{
            try(var file=AnvilRegionFile.open(dir,-1,0,true)){doc.writeTo(file,AnvilCompression.DEFLATE,1);}
            try(var file=AnvilRegionFile.openReadOnly(dir,-1,0)){
                var loaded=ChunkNbtDocument.readFrom(file,pos).orElseThrow();
                var t=reg.readTerrain(loaded,level);
                for(int i=0;i<states.size();i++)
                    require(t.state(i,-15,0)==first+i,"persisted named custom state "+i);
                require(t.oceanFloor(5,0)==-15&&t.oceanFloor(6,0)==-14&&t.worldSurface(1,0)==-14,"reopened derived heightmaps");
            }
        }finally{try(var paths=Files.walk(dir)){for(var f:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(f);}}
        require(stock.properties().stateCount()==first,"stock unchanged");
        System.out.println("37,840 inherited template rows, 12 custom states, native shape/height cases, actual generation count/heightmaps and Anvil reopen");
    }
    private static GeneratedBlockRegistry.State row(String name,int template,Boolean air,Boolean ticks,Boolean fluid,Boolean solid,Boolean replace,
            List<CustomBlockShape.Box> collision,List<CustomBlockShape.Box> support,Integer opacity,Integer emission,boolean callback,boolean weather){
        return GeneratedBlockRegistry.State.fromTemplate(new StringTag("test:"+name),template,
                new GeneratedBlockRegistry.TemplateSettings(air,ticks,fluid,solid,replace,collision,support,opacity,emission,callback,weather));
    }
    private static CustomBlockShape.Box box(double a,double b,double c,double d,double e,double f){
        return new CustomBlockShape.Box(a/16,b/16,c/16,d/16,e/16,f/16);
    }
    private static void require(boolean condition,String why){if(!condition)throw new AssertionError(why);}
}
