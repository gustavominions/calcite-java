package calcite.world;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Map;
import java.util.zip.InflaterInputStream;

/** Exact color tables and integer arithmetic from render/colors.calx and state_map_colors
 * at native c469ddf9 (MIT); state table uses the pinned 26.4.1 state ID order. */
final class SavedMapColors {
    static final int[] BLOCKS={
        0x000000, 0x74A83C, 0xE3D79B, 0xB9BABA, 0xE84A14, 0x8FB4F2, 0xA3A8AC, 0x3F7F2B,
        0xF4F8F9, 0xA0A7B6, 0x93694A, 0x7C7E80, 0x3D6FD6, 0x9A7B4B, 0xECE7DE, 0xD67A2C,
        0xB2509F, 0x6AA5DB, 0xE2CB3A, 0x82CC2A, 0xEE8FB5, 0x4F5254, 0x9B9C97, 0x3E8089,
        0x7F48AC, 0x36499F, 0x674630, 0x5E7A2E, 0xA23430, 0x1E1F22, 0xF3D24C, 0x62D8D0,
        0x3560C8, 0x2FC65A, 0x7D5933, 0x702426, 0xD2B2A2, 0xA45628, 0x96586C, 0x726D8B,
        0xBA8726, 0x687636, 0xA24F50, 0x3C2C27, 0x886B62, 0x575C5E, 0x78495A, 0x4C3E5D,
        0x4F3425, 0x4D542B, 0x90402F, 0x281813, 0xBE3338, 0x964063, 0x5D1B20, 0x1B7F87,
        0x3C908E, 0x582E40, 0x17B386, 0x58585C, 0xD6AE92, 0x7DA796
    };
    private static final Map<String,Integer> BIOMES=Map.ofEntries(
        Map.entry("minecraft:the_void",0x101014),
        Map.entry("minecraft:plains",0x90B65A),
        Map.entry("minecraft:sunflower_plains",0xB5DB4C),
        Map.entry("minecraft:snowy_plains",0xF2F6F8),
        Map.entry("minecraft:ice_spikes",0xB4E3EC),
        Map.entry("minecraft:desert",0xF0C850),
        Map.entry("minecraft:swamp",0x4C6B4F),
        Map.entry("minecraft:mangrove_swamp",0x2C7A58),
        Map.entry("minecraft:forest",0x2F7A35),
        Map.entry("minecraft:dappled_forest",0xB98A2E),
        Map.entry("minecraft:flower_forest",0x6FA548),
        Map.entry("minecraft:birch_forest",0x64A06A),
        Map.entry("minecraft:dark_forest",0x2A4F22),
        Map.entry("minecraft:pale_garden",0xA9B0A5),
        Map.entry("minecraft:old_growth_birch_forest",0x82BD85),
        Map.entry("minecraft:old_growth_pine_taiga",0x6B6A45),
        Map.entry("minecraft:old_growth_spruce_taiga",0x4E5F42),
        Map.entry("minecraft:taiga",0x1F6E60),
        Map.entry("minecraft:snowy_taiga",0x90B8B0),
        Map.entry("minecraft:savanna",0xBDB25F),
        Map.entry("minecraft:savanna_plateau",0xA79D64),
        Map.entry("minecraft:windswept_hills",0x6F7C6F),
        Map.entry("minecraft:windswept_gravelly_hills",0x8E9489),
        Map.entry("minecraft:windswept_forest",0x567A56),
        Map.entry("minecraft:windswept_savanna",0xD9CB74),
        Map.entry("minecraft:jungle",0x4F8A10),
        Map.entry("minecraft:sparse_jungle",0x79A636),
        Map.entry("minecraft:bamboo_jungle",0x9CC21C),
        Map.entry("minecraft:badlands",0xD0602C),
        Map.entry("minecraft:eroded_badlands",0xF0803C),
        Map.entry("minecraft:wooded_badlands",0xA8824E),
        Map.entry("minecraft:meadow",0x7ED08C),
        Map.entry("minecraft:cherry_grove",0xF2A8C8),
        Map.entry("minecraft:grove",0xB9D3C4),
        Map.entry("minecraft:snowy_slopes",0xDCE6EE),
        Map.entry("minecraft:frozen_peaks",0xC3D2F2),
        Map.entry("minecraft:jagged_peaks",0xCBCBD6),
        Map.entry("minecraft:stony_peaks",0x9A958C),
        Map.entry("minecraft:river",0x3C5CE0),
        Map.entry("minecraft:frozen_river",0xA0AEF4),
        Map.entry("minecraft:beach",0xF7E3A0),
        Map.entry("minecraft:snowy_beach",0xF5EFD8),
        Map.entry("minecraft:stony_shore",0x7E7E86),
        Map.entry("minecraft:warm_ocean",0x18C4C0),
        Map.entry("minecraft:lukewarm_ocean",0x1C96C8),
        Map.entry("minecraft:deep_lukewarm_ocean",0x146C96),
        Map.entry("minecraft:ocean",0x1C50B4),
        Map.entry("minecraft:deep_ocean",0x123478),
        Map.entry("minecraft:cold_ocean",0x3A4FA0),
        Map.entry("minecraft:deep_cold_ocean",0x27356E),
        Map.entry("minecraft:frozen_ocean",0x7C8CD2),
        Map.entry("minecraft:deep_frozen_ocean",0x5A6AA6),
        Map.entry("minecraft:mushroom_fields",0xC048C8),
        Map.entry("minecraft:dripstone_caves",0x7A5A44),
        Map.entry("minecraft:lush_caves",0x5AA000),
        Map.entry("minecraft:sulfur_caves",0xD8DC28),
        Map.entry("minecraft:ice_caves",0x6EC6F0),
        Map.entry("minecraft:deep_dark",0x08343C),
        Map.entry("minecraft:nether_wastes",0x96302C),
        Map.entry("minecraft:warped_forest",0x149C88),
        Map.entry("minecraft:crimson_forest",0xE01830),
        Map.entry("minecraft:soul_sand_valley",0x5A4438),
        Map.entry("minecraft:basalt_deltas",0x45404A),
        Map.entry("minecraft:the_end",0xD8D890),
        Map.entry("minecraft:end_highlands",0xB89AD8),
        Map.entry("minecraft:end_midlands",0xCDBE9C),
        Map.entry("minecraft:small_end_islands",0x3A3056),
        Map.entry("minecraft:end_barrens",0x8E8A66)
    );
    private static final int[] Y={-64,0,40,62,63,85,110,160,230,320};
    private static final int[] HEIGHTS={0x120A24,0x1E4E9C,0x3C8CD0,0xA8DCF0,0x2C7A3A,0x8CBF5A,0xEDDF8C,0xB67C46,0x6A4A48,0xFFFFFF};
    private static final byte[] STATES=states();
    private static byte[] states(){
        String compressed=
        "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";
        try(var in=new InflaterInputStream(new ByteArrayInputStream(Base64.getDecoder().decode(compressed)))) {
            byte[] colors=in.readAllBytes();
            if(colors.length!=VanillaWorldRegistries.v26_4_1().blockStates().size())
                throw new IllegalStateException("map state count differs from pinned registry");
            return colors;
        } catch(IOException e){throw new ExceptionInInitializerError(e);}
    }
    static int stateNumber(int state){return STATES[state]&255;}
    /** Native datafix.namespaced, used by the detached render palette only. */
    static String namespaced(String name){
        if(name.equals("DUMMY"))return name;
        int colon=name.indexOf(':');
        return colon<0?"minecraft:"+name:colon==0?"minecraft"+name:name;
    }
    static int biome(String name){
        String key=namespaced(name);
        Integer color=BIOMES.get(key);return color==null?named(key):color;
    }
    static int height(int y){
        if(y<=Y[0])return HEIGHTS[0];
        for(int i=1;i<Y.length;i++)if(y<=Y[i])return between(HEIGHTS[i-1],HEIGHTS[i],y-Y[i-1],Y[i]-Y[i-1]);
        return HEIGHTS[HEIGHTS.length-1];
    }
    static int named(String name){
        int h=0x811c9dc5;
        for(byte b:name.getBytes(StandardCharsets.UTF_8))h=(h^(b&255))*16777619;
        long hash=Integer.toUnsignedLong(h^(h>>>15));
        int hue=(int)(hash%360),strength=55+(int)(hash/360%3)*15,bright=70+(int)(hash/1080%3)*13;
        int most=bright*100,least=bright*(100-strength),part=hue%60;
        int up=least+(most-least)*part/60,down=most-(most-least)*part/60;
        return switch(hue/60){
            case 0->rgb(most,up,least);case 1->rgb(down,most,least);case 2->rgb(least,most,up);
            case 3->rgb(least,down,most);case 4->rgb(up,least,most);default->rgb(most,least,down);
        };
    }
    private static int rgb(int r,int g,int b){return (r*255/10000<<16)|(g*255/10000<<8)|(b*255/10000);}
    static int slope(int color,int rise){
        int steps=Math.clamp(rise,-3,3);
        return steps>=0?between(color,0xffffff,steps*6,100):between(color,0,-steps*9,100);
    }
    static int water(int color,int depth){return between(color,0,Math.clamp(depth,1,30)-1,50);}
    static int between(int a,int b,int part,int whole){
        int out=0;
        for(int shift=0;shift<24;shift+=8){
            int from=(a>>>shift)&255,to=(b>>>shift)&255;
            out|=(from+(to-from)*part/whole)<<shift;
        }
        return out;
    }
}
