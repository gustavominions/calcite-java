import com.sun.source.tree.*;
import com.sun.source.util.*;
import javax.tools.*;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;

/**
 * CAL-3122 for standalone Java test entry points. Parse Java with the JDK rather
 * than treating comments, text blocks or nested callback returns as source code.
 * A wholly skipped test exits 77, a tested early success says "ok", and an
 * explicitly selected command-line submode can return its own output.
 */
public final class StandaloneTestEnds {
    private StandaloneTestEnds() {}

    public static void main(String[] args)throws IOException {
        if(args.length!=1)throw new IllegalArgumentException("expected standalone test source directory");
        var root=Path.of(args[0]);
        List<Path> paths;
        try(var files=Files.walk(root)){
            paths=files.filter(Files::isRegularFile).filter(p->p.getFileName().toString().endsWith("Test.java"))
                    .sorted().toList();
        }
        if(paths.isEmpty())throw new IllegalArgumentException("no standalone test sources");
        var errors=check(paths);
        if(!errors.isEmpty()){
            errors.forEach(System.err::println);
            System.exit(1);
        }
    }

    private static List<String> check(List<Path> paths)throws IOException {
        var compiler=ToolProvider.getSystemJavaCompiler();
        if(compiler==null)throw new IllegalStateException("a full JDK is required to check test endings");
        var diagnostics=new DiagnosticCollector<JavaFileObject>();
        var errors=new ArrayList<String>();
        try(var files=compiler.getStandardFileManager(diagnostics,null,java.nio.charset.StandardCharsets.UTF_8)){
            var task=(JavacTask)compiler.getTask(null,files,diagnostics,List.of("-proc:none","--release","21"),null,
                    files.getJavaFileObjectsFromPaths(paths));
            var positions=Trees.instance(task).getSourcePositions();
            for(var unit:task.parse()){
                String name=Path.of(unit.getSourceFile().toUri()).getFileName().toString();
                for(var declaration:unit.getTypeDecls())if(declaration instanceof ClassTree cls
                        &&name.equals(cls.getSimpleName()+".java")){
                    for(var member:cls.getMembers())if(member instanceof MethodTree method
                            &&method.getName().contentEquals("main")
                            &&method.getModifiers().getFlags().contains(javax.lang.model.element.Modifier.STATIC)
                            &&method.getParameters().size()==1&&method.getBody()!=null){
                        var path=TreePath.getPath(unit,method);
                        var argument=method.getParameters().getFirst().getName().toString();
                        new TreePathScanner<Void,Void>(){
                            @Override public Void visitClass(ClassTree local,Void ignored){return null;}
                            @Override public Void visitLambdaExpression(LambdaExpressionTree fn,Void ignored){return null;}
                            @Override public Void visitReturn(ReturnTree ret,Void ignored){
                                var current=getCurrentPath();
                                if(!hasReceipt(current)&&!explicitSubmode(current,argument)){
                                    long line=unit.getLineMap().getLineNumber(positions.getStartPosition(unit,ret));
                                    errors.add(Path.of(unit.getSourceFile().toUri())+":"+line+
                                            " ends the test without printing ok; use StandaloneSkip.missing for a wholly skipped test");
                                }
                                return null;
                            }
                        }.scan(path,null);
                    }
                }
            }
        }
        for(var diagnostic:diagnostics.getDiagnostics())if(diagnostic.getKind()==Diagnostic.Kind.ERROR)
            errors.add(diagnostic.toString());
        return errors;
    }

    // Require the immediately preceding statement in the same block. Merely
    // mentioning ok in comments, in a nested conditional, or in unrelated output is not a receipt.
    private static boolean hasReceipt(TreePath path) {
        if(!(path.getParentPath().getLeaf() instanceof BlockTree block))return false;
        var statements=block.getStatements();
        int i=statements.indexOf(path.getLeaf());
        if(i<=0||!(statements.get(i-1) instanceof ExpressionStatementTree expression)
                ||!(expression.getExpression() instanceof MethodInvocationTree call))return false;
        String target=call.getMethodSelect().toString();
        if(target.equals("StandaloneSkip.missing")||target.equals("calcite.test.StandaloneSkip.missing"))return true;
        if(call.getArguments().size()!=1||!(call.getArguments().getFirst() instanceof LiteralTree literal))return false;
        return target.equals("System.out.println")&&"ok".equals(literal.getValue())
                ||target.equals("System.out.print")&&"ok\n".equals(literal.getValue());
    }

    private static boolean explicitSubmode(TreePath path,String args) {
        for(var child=path;child.getParentPath()!=null;child=child.getParentPath()){
            var parent=child.getParentPath().getLeaf();
            if(parent instanceof MethodTree)break;
            // Only a then branch whose condition implies a nonempty argument vector
            // is excluded. A no-args branch is the default suite run, not a submode.
            if(parent instanceof IfTree branch&&child.getLeaf()==branch.getThenStatement()
                    &&requiresArguments(branch.getCondition(),args))return true;
        }
        return false;
    }

    private static boolean requiresArguments(ExpressionTree condition,String args) {
        if(condition instanceof ParenthesizedTree p)return requiresArguments(p.getExpression(),args);
        if(!(condition instanceof BinaryTree binary))return false;
        if(binary.getKind()==Tree.Kind.CONDITIONAL_AND)
            return requiresArguments(binary.getLeftOperand(),args)||requiresArguments(binary.getRightOperand(),args);
        if(binary.getKind()==Tree.Kind.CONDITIONAL_OR)
            return requiresArguments(binary.getLeftOperand(),args)&&requiresArguments(binary.getRightOperand(),args);
        if(!(binary.getLeftOperand() instanceof MemberSelectTree length)||!length.getIdentifier().contentEquals("length")
                ||!(length.getExpression() instanceof IdentifierTree id)||!id.getName().contentEquals(args)
                ||!(binary.getRightOperand() instanceof LiteralTree lit)||!(lit.getValue() instanceof Integer n))return false;
        return switch(binary.getKind()){
            case EQUAL_TO -> n>0;
            case NOT_EQUAL_TO -> n==0;
            case GREATER_THAN -> n>=0;
            case GREATER_THAN_EQUAL -> n>0;
            default -> false;
        };
    }
}
