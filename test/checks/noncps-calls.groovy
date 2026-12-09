import org.codehaus.groovy.ast.ClassNode
import org.codehaus.groovy.ast.CodeVisitorSupport
import org.codehaus.groovy.ast.FieldNode
import org.codehaus.groovy.ast.MethodNode
import org.codehaus.groovy.ast.Parameter
import org.codehaus.groovy.ast.expr.ClassExpression
import org.codehaus.groovy.ast.expr.ConstructorCallExpression
import org.codehaus.groovy.ast.expr.DeclarationExpression
import org.codehaus.groovy.ast.expr.Expression
import org.codehaus.groovy.ast.expr.MethodCallExpression
import org.codehaus.groovy.ast.expr.PropertyExpression
import org.codehaus.groovy.ast.expr.StaticMethodCallExpression
import org.codehaus.groovy.ast.expr.VariableExpression
import org.codehaus.groovy.control.CompilationUnit
import org.codehaus.groovy.control.Phases
import org.codehaus.groovy.control.SourceUnit

File root = new File(args.length > 0 ? args[0] : '.').canonicalFile
List<String> problems = []
Map<String, Map<String, Boolean>> transformed = [:]
List<List> parsed = []

Closure nonCps = { MethodNode m -> m.annotations.any { it.classNode.nameWithoutPackage == 'NonCPS' } }

new File(root, 'src').eachFileRecurse { File f ->
    if (!f.name.endsWith('.groovy')) return
    CompilationUnit unit = new CompilationUnit()
    SourceUnit source = unit.addSource(f)
    unit.compile(Phases.CONVERSION)
    source.AST.classes.each { ClassNode cls ->
        Map<String, Boolean> methods = transformed.computeIfAbsent(cls.nameWithoutPackage) { [:] }
        cls.methods.each { MethodNode m -> methods[m.name] = (methods[m.name] ?: false) || !nonCps(m) }
        parsed << [cls, root.toPath().relativize(f.toPath()).toString()]
    }
}

parsed.each { List entry ->
    ClassNode cls = entry[0] as ClassNode
    String file = entry[1] as String
    Map<String, String> fieldTypes = [:]
    cls.fields.each { FieldNode fn -> fieldTypes[fn.name] = fn.type.nameWithoutPackage }
    cls.methods.findAll { MethodNode m -> nonCps(m) }.each { MethodNode m ->
        Map<String, String> types = [:] + fieldTypes
        m.parameters.each { Parameter p -> types[p.name] = p.type.nameWithoutPackage }
        m.code?.visit(new CodeVisitorSupport() {
            void visitDeclarationExpression(DeclarationExpression d) {
                if (d.leftExpression instanceof VariableExpression) {
                    VariableExpression v = d.leftExpression as VariableExpression
                    types[v.name] = v.originType?.nameWithoutPackage
                }
                super.visitDeclarationExpression(d)
            }
        })
        Closure typeOf = { Expression receiver ->
            if (receiver instanceof VariableExpression) {
                if (receiver.name == 'this') return cls.nameWithoutPackage
                if (transformed.containsKey(types[receiver.name])) return types[receiver.name]
                if (transformed.containsKey(receiver.name)) return receiver.name
                return null
            }
            if (receiver instanceof ClassExpression) return receiver.type.nameWithoutPackage
            if (receiver instanceof ConstructorCallExpression) return receiver.type.nameWithoutPackage
            if (receiver instanceof PropertyExpression && receiver.objectExpression instanceof VariableExpression
                    && (receiver.objectExpression as VariableExpression).name == 'this') {
                String t = fieldTypes[receiver.propertyAsString]
                return transformed.containsKey(t) ? t : null
            }
            return null
        }
        m.code?.visit(new CodeVisitorSupport() {
            void visitMethodCallExpression(MethodCallExpression call) {
                String target = call.isImplicitThis() ? cls.nameWithoutPackage : typeOf(call.objectExpression)
                if (target && transformed[target]?.get(call.methodAsString)) {
                    problems << "${file}:${call.lineNumber} @NonCPS ${cls.nameWithoutPackage}.${m.name}() calls ${target}.${call.methodAsString}(), which is CPS-transformed".toString()
                }
                super.visitMethodCallExpression(call)
            }

            void visitPropertyExpression(PropertyExpression property) {
                String target = typeOf(property.objectExpression)
                String name = property.propertyAsString
                if (target && name) {
                    String cap = name.substring(0, 1).toUpperCase() + name.substring(1)
                    String getter = ['get' + cap, 'is' + cap].find { transformed[target]?.get(it) }
                    if (getter) {
                        problems << "${file}:${property.lineNumber} @NonCPS ${cls.nameWithoutPackage}.${m.name}() reads ${target}.${name}, whose getter ${getter}() is CPS-transformed".toString()
                    }
                }
                super.visitPropertyExpression(property)
            }

            void visitStaticMethodCallExpression(StaticMethodCallExpression call) {
                if (transformed[cls.nameWithoutPackage]?.get(call.method)) {
                    problems << "${file}:${call.lineNumber} @NonCPS ${cls.nameWithoutPackage}.${m.name}() calls ${call.method}(), which is CPS-transformed".toString()
                }
                super.visitStaticMethodCallExpression(call)
            }
        })
    }
}

if (problems) {
    println "NONCPS CALL CHECK FAILED - Jenkins runs these calls with the wrong result ('expected to call ... but wound up catching ...'):"
    problems.each { println "  ${it}" }
    println "  Mark the called method @NonCPS as well, or call it from CPS code."
    System.exit(1)
}
println "NONCPS CALL CHECK PASSED - no @NonCPS method calls a CPS-transformed library method"
