package calcite.world;

import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.ByteTag;
import calcite.wire.NbtCodec.StringTag;
import calcite.wire.NbtCodec.Tag;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static calcite.world.StockStructureTemplates.*;

/** Single and list jigsaw elements placed into the center chunk of a fresh feature region. */
final class StructureTemplatePlacement {
    private static final String[] TURNS={"NONE","CLOCKWISE_90","CLOCKWISE_180","COUNTERCLOCKWISE_90"};
    private static final String[] DIR={"north","east","south","west"};
    private final StockStructureTemplates templates;
    private final FeatureFacts facts;
    private final FeatureRegion region;
    private final int cx,cz;

    private record BlockAt(FeatureRegion.Pos pos,int state) {}
    private record Process(String kind,Object data) {}

    StructureTemplatePlacement(StockStructureTemplates templates,FeatureFacts facts,FeatureRegion region,int cx,int cz) {
        this.templates=templates; this.facts=facts; this.region=region; this.cx=cx; this.cz=cz;
    }

    void place(StructureStarts.Piece piece) {
        if(piece.id().equals("minecraft:ecp")) {
            endCity(piece.extra());
            return;
        }
        if(!piece.id().equals("minecraft:jigsaw"))
            throw new UnsupportedOperationException("structure piece placement is not supported: "+piece.id());
        var data=piece.extra();
        int x=integer(data.get("PosX")),y=integer(data.get("PosY")),z=integer(data.get("PosZ"));
        String name=string(data.get("rotation"));
        int turn=-1;
        for(int i=0;i<TURNS.length;i++) if(TURNS[i].equals(name)) turn=i;
        if(turn<0) throw new IllegalArgumentException("unknown jigsaw rotation "+name);
        boolean ignore=data.get("liquid_settings") instanceof StringTag s&&s.value().equals("ignore_waterlogging");
        element(compound(data.get("pool_element")),x,y,z,turn,ignore);
    }

    private void endCity(Map<String,Tag> data) {
        int x=integer(data.get("TPX")),y=integer(data.get("TPY")),z=integer(data.get("TPZ"));
        String rotation=string(data.get("Rot"));
        int turn=-1;
        for(int i=0;i<TURNS.length;i++) if(TURNS[i].equals(rotation)) turn=i;
        if(turn<0) throw new IllegalArgumentException("unknown End city rotation "+rotation);
        boolean overwrite=data.get("OW") instanceof ByteTag flag&&flag.value()!=0;
        var template=templates.template(string(data.get("Template")));
        if(template.palettes().isEmpty()) return;
        int palette=WorldgenRandom.legacy(WorldgenRandom.positionSeed(x,y,z)).nextInt(template.palettes().size());
        var blocks=new ArrayList<BlockAt>();
        for(var block:template.palettes().get(palette)) {
            int[] xz=StructureStarts.transform(block.x(),block.z(),turn,0,0);
            int bx=x+xz[0],by=y+block.y(),bz=z+xz[1],state=block.state();
            if(!inside(bx,by,bz)) continue;
            String kind=FeatureFacts.block(state);
            if(kind.equals("minecraft:structure_block")) {
                if(block.data()!=null&&block.data().children().get("mode") instanceof StringTag mode&&mode.value().equals("DATA"))
                    throw new UnsupportedOperationException("End city data marker requires entity or loot handoff");
                continue;
            }
            if(!overwrite&&kind.equals("minecraft:air")) continue;
            if(kind.equals("minecraft:jigsaw")||facts.blockEntity(state))
                throw new UnsupportedOperationException("End city block requires additional placement at "+bx+","+by+","+bz);
            var pos=new FeatureRegion.Pos(bx,by,bz);
            blocks.add(new BlockAt(pos,waterlog(rotate(state,turn),pos)));
        }
        // End city templates explicitly ignore template entities.
        for(var block:blocks) if(!region.set(block.pos,block.state,2))
            throw new UnsupportedOperationException("End city write outside the feature region");
    }

    private void element(CompoundTag element,int x,int y,int z,int turn,boolean ignoreWater) {
        var fields=element.children();
        String kind=string(fields.get("element_type"));
        switch(kind) {
            case "minecraft:empty_pool_element" -> { return; }
            case "minecraft:list_pool_element" -> {
                for(Tag child:list(fields.get("elements"))) element(compound(child),x,y,z,turn,ignoreWater);
                return;
            }
            case "minecraft:single_pool_element", "minecraft:legacy_single_pool_element" -> { }
            default -> throw new UnsupportedOperationException("unsupported jigsaw element "+kind);
        }
        boolean legacy=kind.equals("minecraft:legacy_single_pool_element");
        boolean rigid=string(fields.get("projection")).equals("rigid");
        boolean water=fields.get("override_liquid_settings") instanceof StringTag liquid
                ? liquid.value().equals("apply_waterlogging") : !ignoreWater;
        var processors=processors(fields.get("processors"));
        var template=templates.template(string(fields.get("location")));
        if(template.palettes().isEmpty()) return;
        int palette=WorldgenRandom.legacy(WorldgenRandom.positionSeed(x,y,z)).nextInt(template.palettes().size());
        var blocks=new ArrayList<BlockAt>();
        for(var block:template.palettes().get(palette)) {
            int[] xz=StructureStarts.transform(block.x(),block.z(),turn,0,0);
            int bx=x+xz[0],by=y+block.y(),bz=z+xz[1],state=block.state();
            // processBlock receives only entries in the initial placement bounds.
            if(!inside(bx,by,bz)) continue;
            if(!legacy&&FeatureFacts.block(state).equals("minecraft:structure_block")) continue;
            if(FeatureFacts.block(state).equals("minecraft:jigsaw")) {
                if(block.data()==null) throw new UnsupportedOperationException("jigsaw without final state");
                var finalState=block.data().children().get("final_state");
                String text=finalState instanceof StringTag s?s.value():"minecraft:air";
                var parsed=BlockStateSyntax.parse(VanillaWorldRegistries.v26_4_1(),text,false);
                if(parsed.cursor()!=text.length()) throw new IllegalArgumentException("invalid jigsaw final state");
                state=parsed.state();
                if(FeatureFacts.block(state).equals("minecraft:structure_void")) continue;
            }
            boolean keep=true;
            for(var p:processors) {
                switch(p.kind) {
                    case "minecraft:block_ignore" -> {
                        if(((java.util.Set<?>)p.data).contains(FeatureFacts.block(state))) keep=false;
                    }
                    case "minecraft:block_rot" -> {
                        float integrity=((Number)p.data).floatValue();
                        var random=WorldgenRandom.legacy(WorldgenRandom.positionSeed(bx,by,bz));
                        if(random.nextFloat()>integrity) keep=false;
                    }
                    case "minecraft:nop" -> { }
                    default -> throw new UnsupportedOperationException("unsupported structure processor "+p.kind);
                }
                if(!keep) break;
            }
            if(!keep) continue;
            if(!rigid) by=region.height(WorldChunk.Heightmap.WORLD_SURFACE_WG,bx,bz)-1+block.y();
            if(legacy&&(FeatureFacts.block(state).equals("minecraft:air")||FeatureFacts.block(state).equals("minecraft:structure_block"))) continue;
            if(!inside(bx,by,bz)) continue;
            if(facts.blockEntity(state)) throw new UnsupportedOperationException("template block entity requires handoff at "+bx+","+by+","+bz);
            state=rotate(state,turn);
            var pos=new FeatureRegion.Pos(bx,by,bz);
            blocks.add(new BlockAt(pos,water?waterlog(state,pos):state));
        }
        // Jigsaw elements use known shape and client-update flags.
        for(var block:blocks) if(!region.set(block.pos,block.state,18))
            throw new UnsupportedOperationException("structure write outside the feature region");
        for(var entity:template.entityAnchors()) {
            int[] at=StructureStarts.transform(entity.x(),entity.z(),turn,0,0);
            if(inside(x+at[0],y+entity.y(),z+at[1]))StockTemplateEntities.place(entity,region,x,y,z,turn);
        }
    }

    private boolean inside(int x,int y,int z) {
        return (x>>4)==cx&&(z>>4)==cz&&y>=region.level().minY()+1&&y<region.level().topExclusive();
    }

    int waterlog(int state,FeatureRegion.Pos pos) {
        int logged=FeatureFacts.property(state,"waterlogged","true");
        if(logged<0) return state;
        int old=region.state(pos);
        if(facts.fluid(old)==0) return state;
        if(!FeatureFacts.block(old).equals("minecraft:water")||!facts.fluidSource(old))
            throw new UnsupportedOperationException("flowing template waterlogging");
        return logged;
    }

    private List<Process> processors(Tag value) {
        if(value instanceof StringTag s&&s.value().equals("minecraft:empty")) return List.of();
        Object raw=value instanceof StringTag s?templates.processors(s.value()):Map.of("processors",list(value instanceof CompoundTag c
                ? c.children().get("processors") : value));
        var map=SurfaceAssets.map(raw);
        var result=new ArrayList<Process>();
        for(var entry:ClimateRouter.list(map.get("processors"))) {
            var p=SurfaceAssets.map(entry);
            String kind=ClimateRouter.qualified(SurfaceAssets.text(p.get("processor_type")));
            switch(kind) {
                case "minecraft:nop" -> result.add(new Process(kind,null));
                case "minecraft:block_ignore" -> {
                    var names=new java.util.HashSet<String>();
                    for(var block:ClimateRouter.list(p.get("blocks"))) {
                        if(block instanceof String s) names.add(ClimateRouter.qualified(s));
                        else throw new UnsupportedOperationException("non-block ignore selector");
                    }
                    result.add(new Process(kind,java.util.Set.copyOf(names)));
                }
                case "minecraft:block_rot" -> {
                    if(p.containsKey("rottable_blocks")) throw new UnsupportedOperationException("selective block rot");
                    result.add(new Process(kind,SurfaceAssets.number(p.get("integrity"))));
                }
                default -> throw new UnsupportedOperationException("unsupported structure processor "+kind);
            }
        }
        return List.copyOf(result);
    }

    static int rotate(int state,int turn) {
        if(turn==0) return state;
        var registry=VanillaWorldRegistries.v26_4_1();
        var block=registry.blockAt(state);
        var indices=block.indices(state-block.first());
        var values=new HashMap<String,String>();
        for(int i=0;i<indices.length;i++) values.put(block.props()[i].name(),block.props()[i].options()[indices[i]]);
        int result=state;
        for(var entry:values.entrySet()) {
            String key=entry.getKey(),old=entry.getValue(),target=key,next=old;
            switch(key) {
                case "facing", "horizontal_facing", "direction" -> next=direction(old,turn);
                case "axis", "horizontal_axis" -> { if((turn&1)!=0) next=old.equals("x")?"z":old.equals("z")?"x":old; }
                case "rotation" -> {
                    try { next=Integer.toString((Integer.parseInt(old)+4*turn)&15); }
                    catch(NumberFormatException bad) { throw new UnsupportedOperationException("unsupported rotation property"); }
                }
                case "orientation" -> {
                    var parts=old.split("_");
                    if(parts.length!=2) throw new UnsupportedOperationException("unsupported orientation property");
                    next=direction(parts[0],turn)+"_"+direction(parts[1],turn);
                }
                case "shape" -> {
                    if(block.name().endsWith("rail")) next=rail(old,turn);
                    else if(!block.name().endsWith("_stairs")) throw new UnsupportedOperationException("unsupported shape rotation: "+block.name());
                }
                case "north", "east", "south", "west" -> target=direction(key,turn);
                default -> { }
            }
            if(!target.equals(key)||!next.equals(old)) {
                result=FeatureFacts.property(result,target,next);
                if(result<0) throw new UnsupportedOperationException("invalid rotated property on "+block.name());
            }
        }
        return result;
    }

    private static String direction(String value,int turn) {
        for(int i=0;i<4;i++) if(DIR[i].equals(value)) return DIR[(i+turn)&3];
        return value;
    }

    private static String rail(String shape,int turn) {
        if(shape.startsWith("ascending_")) return "ascending_"+direction(shape.substring(10),turn);
        String[] ends=shape.split("_");
        if(ends.length!=2) throw new UnsupportedOperationException("unsupported rail shape "+shape);
        String a=direction(ends[0],turn),b=direction(ends[1],turn);
        for(String candidate:List.of("north_south","east_west","south_east","south_west","north_west","north_east")) {
            var pair=candidate.split("_");
            if(pair[0].equals(a)&&pair[1].equals(b)||pair[0].equals(b)&&pair[1].equals(a)) return candidate;
        }
        throw new UnsupportedOperationException("unsupported rail shape "+shape);
    }
}
