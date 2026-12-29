package calcite.world;

import calcite.plugin.CalciteV1ResourcePreview;
import java.io.IOException;
import java.util.*;
import java.util.regex.Pattern;

/** A fail-closed ordinary literal TOML manifest family for explicit asset selection.
 * This is not a plugin manifest loader. Unsupported grammar is rejected in full,
 * never scanned heuristically for page paths. Nothing in the document is executed. */
public final class LocalAssetManifest {
    private LocalAssetManifest(){}
    private static final Pattern ENTRY=Pattern.compile("([A-Za-z0-9_-]+)[ \t]*=[ \t]*(?:\"([^\"\\\\\\p{Cntrl}]*)\"|'([^'\\p{Cntrl}]*)')[ \t]*(?:#.*)?");
    private static final Pattern DIRECTORY=Pattern.compile("\\[directory\\][ \t]*(?:#.*)?");
    private static final String ID="[a-z][a-z0-9_-]{0,63}";
    private static final Set<String> REQUIRE=Set.of("id","version","api_version");
    record Selection(String id,Set<String> pageFiles){
        Selection{pageFiles=Set.copyOf(pageFiles);}
    }
    /** The same complete narrow literal family, reused for a detached bundle label/pin. */
    public static void requireLiteralIdentity(String text,String expected)throws IOException{parse(text,expected);}
    static Selection parse(String text,String expected)throws IOException{
        // BOM, raw controls, lone CR and escapes/multiline/table/path constructs beyond
        // this ordinary literal family are not silently accepted as native exclusions.
        for(int i=0;i<text.length();i++){
            char c=text.charAt(i);
            if(c==0x7f||c<32&&c!='\n'&&c!='\t'&&(c!='\r'||i+1>=text.length()||text.charAt(i+1)!='\n'))
                throw new IOException("unsupported local asset manifest control character");
        }
        boolean directory=false;
        var root=new HashMap<String,String>();var page=new HashMap<String,String>();
        for(String raw:text.lines().toList()){
            String line=raw.strip();
            // Do not accept Unicode whitespace or alternate table/dotted-key spellings.
            if(!raw.trim().equals(line))throw new IOException("unsupported local asset manifest spacing");
            if(line.isEmpty()||line.startsWith("#"))continue;
            if(DIRECTORY.matcher(line).matches()){
                if(directory||root.containsKey("directory"))throw new IOException("duplicate local asset directory table");
                directory=true;continue;
            }
            var entry=ENTRY.matcher(line);
            if(!entry.matches())throw new IOException("unsupported local asset manifest declaration");
            String key=entry.group(1),value=entry.group(2)!=null?entry.group(2):entry.group(3);
            var selected=directory?page:root;
            if(selected.putIfAbsent(key,value)!=null)throw new IOException("duplicate local asset manifest key: "+key);
        }
        if(!root.keySet().containsAll(REQUIRE)||!root.get("id").matches(ID)||!root.get("id").equals(expected)
                ||Set.of("minecraft","calcite").contains(expected)||root.get("version").isBlank()||root.get("api_version").isBlank())
            throw new IOException("local asset manifest requires matching literal id, version and api_version");
        var excluded=new HashSet<String>();
        for(String key:List.of("description_file","translations_file")){
            String name=page.get(key);if(name==null)continue;
            String suffix=key.equals("description_file")?".md":".json";
            if(!name.startsWith("assets/")||!name.endsWith(suffix)||CalciteV1ResourcePreview.nameFault(name).isPresent())
                throw new IOException("local asset directory page must have a portable assets/ "+suffix+" name");
            // Reference comparison only. Never open a path whose spelling came from TOML.
            excluded.add(name);
        }
        return new Selection(expected,excluded);
    }
}
