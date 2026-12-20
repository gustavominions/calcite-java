package calcite.world;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.ZipInputStream;

import calcite.data.JsonReader;
import calcite.data.JsonReader.NumberToken;

/** Passive Gson tree parsing using only the library in the verified local vanilla bundle. */
public final class BundledJsonTree {
    private final Method parse,isNull,isArray,isObject,isNumber,isBoolean,string,flag,entries;

    private BundledJsonTree(ClassLoader loader) throws ReflectiveOperationException {
        var element=loader.loadClass("com.google.gson.JsonElement");
        var primitive=loader.loadClass("com.google.gson.JsonPrimitive");
        parse=loader.loadClass("com.google.gson.JsonParser").getMethod("parseString",String.class);
        isNull=element.getMethod("isJsonNull");
        isArray=element.getMethod("isJsonArray");
        isObject=element.getMethod("isJsonObject");
        isNumber=primitive.getMethod("isNumber");
        isBoolean=primitive.getMethod("isBoolean");
        string=element.getMethod("getAsString");
        flag=element.getMethod("getAsBoolean");
        entries=loader.loadClass("com.google.gson.JsonObject").getMethod("entrySet");
    }

    static BundledJsonTree open(byte[] jar) throws IOException {
        var classes=new HashMap<String,byte[]>();
        int total=0;
        try(var zip=new ZipInputStream(new ByteArrayInputStream(jar))) {
            for(var entry=zip.getNextEntry();entry!=null;entry=zip.getNextEntry()) {
                String path=entry.getName();
                if(!path.startsWith("com/google/gson/")||!path.endsWith(".class")) continue;
                byte[] bytes=zip.readNBytes(65_537);
                total=Math.addExact(total,bytes.length);
                if(bytes.length>65_536||total>2<<20) throw new IOException("bundled Gson classes exceed bounds");
                String name=path.substring(0,path.length()-6).replace('/','.');
                if(classes.putIfAbsent(name,bytes)!=null) throw new IOException("duplicate bundled Gson class");
            }
        }
        var loader=new ClassLoader(ClassLoader.getPlatformClassLoader()) {
            @Override protected Class<?> findClass(String name) throws ClassNotFoundException {
                byte[] bytes=classes.get(name);
                if(bytes==null) throw new ClassNotFoundException(name);
                return defineClass(name,bytes,0,bytes.length);
            }
        };
        try { return new BundledJsonTree(loader); }
        catch(ReflectiveOperationException error) { throw new IOException("could not load bundled Gson reader",error); }
    }

    public record Parsed(Object value,String syntaxError) {}

    public Parsed read(String json) {
        try { return new Parsed(tree(parse.invoke(null,json),0),null); }
        catch(InvocationTargetException ex) {
            Throwable cause=ex.getCause();
            if(cause.getClass().getName().equals("com.google.gson.JsonSyntaxException"))
                return new Parsed(null,cause.getMessage());
            throw new IllegalStateException("bundled component JSON reader failed",cause);
        } catch(ReflectiveOperationException ex) {
            throw new IllegalStateException("bundled component JSON reader failed",ex);
        }
    }

    private Object tree(Object element,int depth) throws ReflectiveOperationException {
        if(depth>255) throw new IllegalArgumentException("component JSON tree exceeds depth limit");
        if((boolean)isNull.invoke(element)) return null;
        if((boolean)isArray.invoke(element)) {
            var result=new ArrayList<Object>();
            for(Object child:(Iterable<?>)element) result.add(tree(child,depth+1));
            return result;
        }
        if((boolean)isObject.invoke(element)) {
            var result=new LinkedHashMap<String,Object>();
            for(Object entry:(Iterable<?>)entries.invoke(element)) {
                var member=(Map.Entry<?,?>)entry;
                result.put((String)member.getKey(),tree(member.getValue(),depth+1));
            }
            return result;
        }
        if((boolean)isBoolean.invoke(element)) return flag.invoke(element);
        String text=(String)string.invoke(element);
        // Component strings retain UTF-16 units through NBT serialization.
        return (boolean)isNumber.invoke(element)?new NumberToken(text):text;
    }
}
