package calcite.world;

/** Read-only view of the same state properties the chunk codec reads. */
public final class CommandBlockProperties {
    private static final class Registry {
        static final VanillaWorldRegistries DATA=VanillaWorldRegistries.v26_4_1();
    }
    private CommandBlockProperties() {}
    public static boolean defined(String name) { return Registry.DATA.definedBlock(name)!=null; }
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
