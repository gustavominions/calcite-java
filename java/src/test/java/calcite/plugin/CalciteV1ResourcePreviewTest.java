package calcite.plugin;

import java.util.Collections;
import java.util.List;
import java.util.Optional;
import static calcite.plugin.CalciteV1ResourcePreview.*;

public final class CalciteV1ResourcePreviewTest {
    private static final String DESCRIPTION = "assets/Description.md", TRANSLATIONS = "assets/l10n/text.json";
    private static final References NONE = new References(Optional.empty(),Optional.empty(),Optional.empty());
    private CalciteV1ResourcePreviewTest() {}

    public static void main(String[] args) {
        syntaxAndClashes();
        referencesAndHeaders();
        System.out.println("CalciteV1ResourcePreviewTest: ok (original main/name/collision matrices, exact references and metadata size caps)");
    }

    private static void syntaxAndClashes() {
        var names = List.of("", "a".repeat(201), "assets//view.md", "assets/" + "b".repeat(101), "assets/é.md",
                "assets/.view.md", "assets/com0.txt", "assets/LPT9.meta", "assets/", "plugin.toml",
                "native/linux-x64.so", "assets/desc.MD");
        NameFault[] faults = {NameFault.EMPTY, NameFault.LONG, NameFault.EMPTY_PART, NameFault.LONG_PART,
                NameFault.CHARACTER, NameFault.DOT, NameFault.DEVICE, NameFault.DEVICE, null, null, null, null};
        for (int i = 0; i < faults.length; i++)
            if (!nameFault(names.get(i)).equals(Optional.ofNullable(faults[i]))) throw new AssertionError("name category " + i);
        var sourceOnly = ".\\src\\main.calx";
        if (mainFault(sourceOnly).isPresent() || nameFault(sourceOnly).isEmpty())
            throw new AssertionError("source syntax was mistaken for portable archive syntax");
        for (String main : List.of("./src/main.calx", "src/Main.calx"))
            if (mainFault(main).isPresent()) throw new AssertionError("legal source metadata " + main);
        eq(mainFault(""), MainFault.EMPTY);
        eq(mainFault("-entry.calx"), MainFault.OPTION);
        eq(mainFault("/entry.calx"), MainFault.NOT_RELATIVE);
        eq(mainFault("X:entry.calx"), MainFault.NOT_RELATIVE);
        eq(mainFault("src/../entry.calx"), MainFault.COMPONENT);
        eq(mainFault("src//entry.calx"), MainFault.COMPONENT);
        eq(mainFault("src/entry.CALX"), MainFault.SUFFIX);

        eq(firstClash(List.of("assets/README.md","assets/readme.md")), new Clash(ClashKind.CASE, "assets/readme.md"));
        eq(firstClash(List.of("Assets/one.md","assets/two.md")), new Clash(ClashKind.FOLDER_CASE, "assets/"));
        eq(firstClash(List.of("assets/readme/icon.png","assets/readme")), new Clash(ClashKind.FILE_AS_FOLDER, "assets/readme"));
        eq(firstClash(List.of("assets/readme","assets/readme/icon.png","ASSETS/README")),
                new Clash(ClashKind.CASE, "ASSETS/README"));
        if (firstClash(List.of("assets/","assets/readme.md")).isPresent()) throw new AssertionError("explicit folder");
        reject(() -> firstClash(List.of("assets//preview.md")));
        reject(() -> mainFault("a".repeat(4097)));
    }

    private static void referencesAndHeaders() {
        var assets = List.of(new Header("plugin.toml",1_048_576), new Header("assets/",0),
                new Header(DESCRIPTION,80_000), new Header(TRANSLATIONS,450_000));
        var refs = new References(Optional.of("./src/main.calx"), Optional.of(DESCRIPTION),Optional.of(TRANSLATIONS));
        var preview = inspect(assets,refs);
        if (!preview.headers().isEmpty() || preview.aggregateDeclaredSizeExceeded() || preview.clash().isPresent()
                || preview.main().isPresent() || preview.description().isPresent() || preview.translations().isPresent())
            throw new AssertionError("exact-case metadata and size ceilings were not accepted");
        eq(inspect(assets,new References(Optional.empty(),Optional.of("assets/description.md"),Optional.empty())).description(),
                new ResourceIssue("assets/description.md",ResourceFault.MISSING_FROM_METADATA));
        eq(inspect(assets,new References(Optional.empty(),Optional.of("assets/Description.MD"),Optional.empty())).description(),
                new ResourceIssue("assets/Description.MD",ResourceFault.WRONG_LOCATION_OR_SUFFIX));
        eq(inspect(assets,new References(Optional.empty(),Optional.empty(),Optional.of("data/text.json"))).translations(),
                new ResourceIssue("data/text.json",ResourceFault.WRONG_LOCATION_OR_SUFFIX));
        eq(inspect(assets,new References(Optional.empty(),Optional.of("assets//preview.md"),Optional.empty())).description(),
                new ResourceIssue("assets//preview.md",ResourceFault.INVALID_NAME));
        var tooBig = inspect(List.of(new Header(DESCRIPTION,80_001),new Header(TRANSLATIONS,450_001)),refs);
        eq(tooBig.description(), new ResourceIssue(DESCRIPTION,ResourceFault.DECLARED_SIZE));
        eq(tooBig.translations(), new ResourceIssue(TRANSLATIONS,ResourceFault.DECLARED_SIZE));
        if (!tooBig.headers().isEmpty()) throw new AssertionError("listing limit confused with runtime archive limit");

        int manifestCap=LegacyBundle.MANIFEST_MAX;
        var packCaps=inspect(List.of(new Header("pack.mcmeta",manifestCap),
                new Header("data/pack.mcmeta",manifestCap+1)),NONE);
        if(!packCaps.headers().isEmpty())throw new AssertionError("local root/nested pack limits");
        var tooBigPack=inspect(List.of(new Header("pack.mcmeta",manifestCap+1)),NONE);
        if(tooBigPack.headers().size()!=1||!tooBigPack.headers().getFirst().invalidDeclaredSize())
            throw new AssertionError("root pack metadata size cap missing");
        long cap = LegacyBundle.ENTRY_MAX;
        var four = List.of(new Header("assets/a",cap),new Header("assets/b",cap),
                new Header("assets/c",cap),new Header("assets/d",cap));
        if (inspect(four,NONE).aggregateDeclaredSizeExceeded()) throw new AssertionError("inclusive archive size boundary");
        var aggregate = new java.util.ArrayList<>(four);
        aggregate.add(new Header("assets/x",1));
        if (!inspect(aggregate,NONE).aggregateDeclaredSizeExceeded()) throw new AssertionError("aggregate declared size not checked");
        var overflow = inspect(List.of(new Header("plugin.toml",1_048_577), new Header("assets/oversized",Long.MAX_VALUE),
                new Header("assets/negative",-1),new Header("assets//odd",0)),NONE);
        if (!overflow.aggregateDeclaredSizeExceeded() || overflow.headers().size() != 4
                || !overflow.headers().get(0).invalidDeclaredSize() || !overflow.headers().get(1).invalidDeclaredSize()
                || !overflow.headers().get(2).invalidDeclaredSize() || overflow.clash().isPresent()) throw new AssertionError("header faults");
        eq(overflow.headers().get(3).nameFault(),NameFault.EMPTY_PART);
        eq(inspect(List.of(new Header("Assets/one.md",1), new Header("assets/two.md",1)),NONE).clash(),
                new Clash(ClashKind.FOLDER_CASE, "assets/"));
        reject(() -> inspect(Collections.nCopies(4097,new Header("plugin.toml",1)),NONE));
    }

    private static void eq(Optional<?> value,Object expected) {
        if (!value.equals(Optional.of(expected))) throw new AssertionError(value + " != " + expected);
    }
    private static void reject(Runnable action) {
        try { action.run(); } catch (IllegalArgumentException expected) { return; }
        throw new AssertionError("invalid preview bound or precondition was accepted");
    }
}
