package calcite.world;

import java.util.Arrays;
import java.util.List;
import java.util.stream.IntStream;

/** Read-only view of the same state properties the chunk codec reads. */
public final class CommandBlockProperties {
    private static final class Registry {
        static final VanillaWorldRegistries DATA=VanillaWorldRegistries.v26_4_1();
    }
    private static final class Names {
        static final List<String> VALUE=IntStream.range(0,Registry.DATA.blockTypeCount())
                .mapToObj(Registry.DATA::blockName).sorted().toList();
    }
    private CommandBlockProperties() {}
    public static boolean defined(String name) { return Registry.DATA.definedBlock(name)!=null; }
    public record Choices(String name,List<String> values,boolean numeric) {
        public Choices {values=List.copyOf(values);}
    }
    /** Immutable names and property options from the very same registry as defined/accepts. */
    public static List<String> names(){return Names.VALUE;}
    public static List<Choices> choices(String name){
        var block=Registry.DATA.definedBlock(name);
        if(block==null)return List.of();
        return Arrays.stream(block.props()).map(p->new Choices(p.name(),List.of(p.options()),p.firstInteger()!=null)).toList();
    }
    public static boolean hasBlockEntity(String name){
        var block=Registry.DATA.definedBlock(name);
        return block!=null&&BlockEntityStates.hasBlockEntity(block.first()+block.defaultOffset());
    }
    public static boolean hasProperty(String name,String key) {
        var block=Registry.DATA.definedBlock(name);
        if (block==null) return false;
        for (var prop:block.props()) if (prop.name().equals(key)) return true;
        return false;
    }
    public static boolean accepts(String name,String key,String value) {
        var block=Registry.DATA.definedBlock(name);
        if (block==null) return false;
        for (var prop:block.props()) if (prop.name().equals(key)) return prop.index(value)>=0;
        return false;
    }
}
