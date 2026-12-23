package calcite.runtime;

import calcite.game.PlayerCrafting.Recipe;
import calcite.wire.ScalarItemStacks;
import calcite.wire.ScalarItemStacks.*;
import calcite.world.StockItemData;
import java.util.Arrays;
import java.util.List;
import java.util.function.BooleanSupplier;

/** DyeColor.getMixedColor, compiled from the dimension's verified stock crafting recipes. */
final class StockSheepColors {
    private final byte[] recipes;
    private StockSheepColors(byte[] recipes){this.recipes=recipes;}
    private static byte[] empty(){var out=new byte[16*16];Arrays.fill(out,(byte)-1);return out;}
    private static void put(byte[] table,DyeColor a,DyeColor b,DyeColor color){
        table[a.ordinal()*16+b.ordinal()]=table[b.ordinal()*16+a.ordinal()]=(byte)color.ordinal();
    }
    private static final StockSheepColors STOCK=stockTable();

    // Detached owners use the nine stock two-dye recipes (the pinned catalog is checked in tests).
    private static StockSheepColors stockTable(){
        var a=empty();
        put(a,DyeColor.BLUE,DyeColor.GREEN,DyeColor.CYAN);
        put(a,DyeColor.BLACK,DyeColor.WHITE,DyeColor.GRAY);
        put(a,DyeColor.BLUE,DyeColor.WHITE,DyeColor.LIGHT_BLUE);
        put(a,DyeColor.GRAY,DyeColor.WHITE,DyeColor.LIGHT_GRAY);
        put(a,DyeColor.GREEN,DyeColor.WHITE,DyeColor.LIME);
        put(a,DyeColor.PURPLE,DyeColor.PINK,DyeColor.MAGENTA);
        put(a,DyeColor.RED,DyeColor.YELLOW,DyeColor.ORANGE);
        put(a,DyeColor.RED,DyeColor.WHITE,DyeColor.PINK);
        put(a,DyeColor.BLUE,DyeColor.RED,DyeColor.PURPLE);
        return new StockSheepColors(a);
    }
    static StockSheepColors stock(){return STOCK;}

    static StockSheepColors compile(StockCraftingRecipes catalog){
        var table=empty();var colors=DyeColor.values();var stacks=new Stack[colors.length];
        for(var c:colors)stacks[c.ordinal()]=new Stack(StockItemData.id("minecraft:"+c.saved()+"_dye"),1,List.of());
        // Two occupied adjacent cells: only these ordinary recipes can match the 2 x 1 input.
        // Preserve recipe-manager priority even if a matched result has no DYE component.
        var pairRecipes=catalog.recipes().stream().filter(r->r.ingredients().size()==2
                &&(r.shapeless()||r.width()==2&&r.height()==1)).toList();
        var items=ScalarItemStacks.builtin();
        for(int a=0;a<16;a++)for(int b=0;b<16;b++){
            Stack result=null;
            for(var recipe:pairRecipes)if(matches(recipe,stacks[a],stacks[b])){result=recipe.result();break;}
            if(result==null){
                var special=catalog.computed(List.of(stacks[a],stacks[b]),2,1,ignored->null);
                if(special!=null)result=special.result();
            }
            if(result!=null&&items.effective(result,Component.DYE) instanceof DyeColor dye)
                table[a*16+b]=(byte)dye.ordinal();
        }
        return new StockSheepColors(table);
    }
    private static boolean matches(Recipe<Stack> recipe,Stack a,Stack b){
        var x=recipe.ingredients().get(0);var y=recipe.ingredients().get(1);
        // A shaped 2 x 1 has its mirrored match, and a shapeless one matches either assignment.
        return x.matches(a)&&y.matches(b)||x.matches(b)&&y.matches(a);
    }
    int recipe(int a,int b){
        if(a<0||a>=16||b<0||b>=16)throw new IllegalArgumentException("sheep dye color");
        return recipes[a*16+b];
    }
    int mix(int a,int b,BooleanSupplier levelRandom){
        int mixed=recipe(a,b);
        // No recipe, including two dyes of the same color, draws from the level.
        return mixed>=0?mixed:levelRandom.getAsBoolean()?a:b;
    }
}
