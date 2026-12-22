package calcite.world;

import calcite.wire.NbtCodec.*;

/** The part of the saved pool element codec needed to decide whether a piece has a box. */
final class SavedPoolElement {
    enum Box { ABSENT, PRESENT, INVALID }
    private SavedPoolElement() {}

    static Box box(Tag data) {
        if(!(data instanceof CompoundTag c))return Box.INVALID;
        var m=c.children();
        String type=id(m.get("element_type"));
        if(type==null)return Box.INVALID;
        if(type.equals("minecraft:empty_pool_element"))return Box.ABSENT;
        String projection=SavedStructureIndex.text(m,"projection");
        if(!projection.equals("rigid")&&!projection.equals("terrain_matching"))return Box.INVALID;
        if(m.containsKey("corner_constraint")&&!corners(m.get("corner_constraint")))return Box.INVALID;
        return switch(type) {
            case "minecraft:single_pool_element","minecraft:legacy_single_pool_element" -> {
                if(id(m.get("location"))==null)yield Box.INVALID;
                var processors=m.get("processors");
                if(processors instanceof CompoundTag held)processors=held.children().get("processors") instanceof ListTag list?list:null;
                if(!(processors instanceof ListTag) && id(processors)==null)yield Box.INVALID;
                if(m.containsKey("override_liquid_settings")) {
                    String liquid=SavedStructureIndex.text(m,"override_liquid_settings");
                    if(!liquid.equals("apply_waterlogging")&&!liquid.equals("ignore_waterlogging"))yield Box.INVALID;
                }
                yield Box.PRESENT;
            }
            case "minecraft:feature_pool_element" -> m.get("feature") instanceof CompoundTag || id(m.get("feature"))!=null?Box.PRESENT:Box.INVALID;
            case "minecraft:list_pool_element" -> {
                if(!(m.get("elements") instanceof ListTag list))yield Box.INVALID;
                boolean any=false;
                for(var element:list.elements()) {
                    var child=box(element);
                    if(child==Box.INVALID)yield Box.INVALID;
                    if(child==Box.PRESENT)any=true;
                }
                yield any?Box.PRESENT:Box.INVALID;
            }
            default -> Box.INVALID;
        };
    }
    private static String id(Tag tag) {
        return tag instanceof StringTag s?BlockEntitySaveOracle.parseId(s.value()).id():null;
    }
    private static boolean corners(Tag tag) {
        if(!(tag instanceof ListTag list)||list.elements().isEmpty()||list.elements().size()>10)return false;
        for(var item:list.elements()) {
            if(!(item instanceof CompoundTag c))return false;
            var m=c.children();
            if(id(m.get("density_function"))==null)return false;
            var density=range(m.get("acceptable_density"));
            if(density==null || density[0].doubleValue()>density[1].doubleValue())return false;
            if(m.containsKey("padding")) {
                var n=BlockEntitySaveOracle.number(m.get("padding"));
                if(n==null || n.intValue()<0 || n.intValue()>8)return false;
            }
            String corners=m.containsKey("corners")?SavedStructureIndex.text(m,"corners"):"all";
            if(!corners.equals("all")&&!corners.equals("top")&&!corners.equals("bottom"))return false;
            var required=range(m.get("required_corners"));
            if(required==null)return false;
            int lo=required[0].intValue(),hi=required[1].intValue();
            if(lo<1 || hi>(corners.equals("all")?8:4) || lo>hi)return false;
        }
        return true;
    }
    private static Number[] range(Tag tag) {
        Tag a=tag,b=tag;
        if(tag instanceof CompoundTag c) {
            a=c.children().get("min_inclusive");b=c.children().get("max_inclusive");
        } else if(tag instanceof ListTag l) {
            if(l.elements().size()!=2)return null;
            a=l.elements().get(0);b=l.elements().get(1);
        }
        var lo=BlockEntitySaveOracle.number(a);var hi=BlockEntitySaveOracle.number(b);
        return lo==null || hi==null?null:new Number[]{lo,hi};
    }
}
