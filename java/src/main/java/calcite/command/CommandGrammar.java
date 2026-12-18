package calcite.command;

// Derived from upstream MIT Calcite sources; see META-INF/LICENSE-CALCITE.txt.
// Copyright (c) 2026 Aaen Studios.

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;

/** Pinned grammar topology and resource names, with no executable delegates. */
final class CommandGrammar {
    record Node(int kind, int level, boolean executable, int redirect, String name,
                String parser, byte[] properties, List<Integer> children) {}
    private record Raw(int parent,int flags,int redirect,String name,String parser,byte[] properties) {}

    final List<Node> nodes;
    final Set<String> entities;
    private CommandGrammar(List<Node> nodes,Set<String> entities) {
        this.nodes = List.copyOf(nodes);
        this.entities = Set.copyOf(entities);
    }

    static CommandGrammar load() {
        var resource=CommandGrammar.class.getResourceAsStream("/calcite/command/vanilla-26.4.1.tsv");
        if (resource==null) throw new IllegalStateException("missing pinned command grammar");
        try (var reader=new BufferedReader(new InputStreamReader(resource,StandardCharsets.UTF_8))) {
            var raw=new ArrayList<Raw>();
            var entities=new HashSet<String>();
            for (String line;(line=reader.readLine())!=null;) {
                if (line.startsWith("#")) continue;
                String[] item=line.split("\t",-1);
                if (item.length==2 && item[0].equals("entity")) {
                    if (!entities.add("minecraft:"+item[1])) throw new IllegalStateException("duplicate entity");
                    continue;
                }
                if (item.length!=9 || !item[8].equals("-") || !item[0].equals("node")
                        || Integer.parseInt(item[1])!=raw.size())
                    throw new IllegalStateException("malformed command grammar row");
                raw.add(new Raw(Integer.parseInt(item[2]),Integer.parseInt(item[3]),
                        Integer.parseInt(item[4]),item[5],item[6],HexFormat.of().parseHex(item[7])));
            }
            if (raw.size()!=2471 || entities.size()<160) throw new IllegalStateException("incomplete command grammar");
            var children=new ArrayList<ArrayList<Integer>>();
            for (int i=0;i<raw.size();i++) children.add(new ArrayList<>());
            for (int i=1;i<raw.size();i++) {
                int parent=raw.get(i).parent;
                if (parent<0 || parent>=i) throw new IllegalStateException("invalid command grammar parent");
                children.get(parent).add(i);
            }
            var nodes=new ArrayList<Node>();
            for (int i=0;i<raw.size();i++) {
                var n=raw.get(i);
                if (n.redirect<-1 || n.redirect>=raw.size()) throw new IllegalStateException("invalid command redirect");
                nodes.add(new Node(n.flags&3,(n.flags>>>3)&7,(n.flags&4)!=0,n.redirect,n.name,
                        n.parser,n.properties,List.copyOf(children.get(i))));
            }
            return new CommandGrammar(nodes,entities);
        } catch (IOException failure) {
            throw new IllegalStateException("cannot read pinned command grammar",failure);
        }
    }
}
