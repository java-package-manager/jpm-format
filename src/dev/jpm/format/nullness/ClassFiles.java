package dev.jpm.format.nullness;

import dev.jpm.format.api.TypeInfo;

import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;
import javax.tools.JavaFileObject;
import java.io.IOException;
import java.io.InputStream;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeModel;
import java.lang.classfile.Instruction;
import java.lang.classfile.Label;
import java.lang.classfile.MethodModel;
import java.lang.classfile.Opcode;
import java.lang.classfile.TypeKind;
import java.lang.classfile.constantpool.ClassEntry;
import java.lang.classfile.instruction.BranchInstruction;
import java.lang.classfile.instruction.ConstantInstruction;
import java.lang.classfile.instruction.ExceptionCatch;
import java.lang.classfile.instruction.FieldInstruction;
import java.lang.classfile.instruction.InvokeDynamicInstruction;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.classfile.instruction.LabelTarget;
import java.lang.classfile.instruction.LoadInstruction;
import java.lang.classfile.instruction.LookupSwitchInstruction;
import java.lang.classfile.instruction.NewMultiArrayInstruction;
import java.lang.classfile.instruction.NewPrimitiveArrayInstruction;
import java.lang.classfile.instruction.NewReferenceArrayInstruction;
import java.lang.classfile.instruction.ReturnInstruction;
import java.lang.classfile.instruction.StoreInstruction;
import java.lang.classfile.instruction.TableSwitchInstruction;
import java.lang.classfile.instruction.TypeCheckInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.MethodTypeDesc;
import java.lang.reflect.AccessFlag;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * The constants of libraries and the JDK that are never null, which no annotation says: their class files show what a
 * {@code static final} field is set to, such as a new object, or the result of a static method that returns one. What is not
 * certain counts as not known.
 */
final class ClassFiles {
    /**
     * Longer methods are not looked into, and neither are calls deeper within each other.
     */
    private static final int MAX_ELEMENTS = 20_000;
    private static final int MAX_DEPTH = 8;

    /**
     * What makes lambdas and joins strings.
     */
    private static final Set<String> FACTORIES = Set.of(
            "Ljava/lang/invoke/LambdaMetafactory;", "Ljava/lang/invoke/StringConcatFactory;"
    );

    /**
     * The code of a static method of {@code owner}, or of its {@code initializer}. {@code targets} are the labels something
     * jumps to; the variables before {@code parameters} are the method's parameters, of which nothing is known.
     */
    private record Body(
            String owner, boolean initializer, List<CodeElement> code, Set<Label> targets,
            int parameters
    ) {
    }

    private final TypeInfo ti;
    private final Map<String, Optional<ClassModel>> classes = new HashMap<>();
    private final Map<Element, Boolean> fields = new HashMap<>();

    ClassFiles(TypeInfo ti) {
        this.ti = ti;
    }

    /**
     * True if {@code e} is a constant of a class file that is certain to hold an object once its class is initialized.
     */
    boolean isNeverNull(Element e) {
        if (e.getKind() != ElementKind.FIELD
                || !e.getModifiers().containsAll(Set.of(Modifier.STATIC, Modifier.FINAL))
                || !(e.getEnclosingElement() instanceof TypeElement owner))
            return false;
        if (e.asType().getKind().isPrimitive()) return false;
        if (e instanceof VariableElement v && v.getConstantValue() != null) return true;
        Boolean known = fields.get(e);
        if (known != null) return known;
        String name = ti.elements().getBinaryName(owner).toString();
        boolean out;
        try {
            out = field(name, e.getSimpleName().toString(), new HashSet<>());
        } catch (IllegalArgumentException malformed) {
            out = false;
        }
        fields.put(e, out);
        return out;
    }

    private boolean field(String owner, String name, Set<String> way) {
        ClassModel c = read(owner);
        if (c == null || way.size() >= MAX_DEPTH || !way.add(owner + "." + name)) return false;
        boolean constant = c.fields()
                .stream()
                .anyMatch(f -> f.fieldName().equalsString(name)
                        && f.flags().has(AccessFlag.STATIC)
                        && f.flags().has(AccessFlag.FINAL));
        boolean out = constant && method(c, "<clinit>", "()V").map(m -> isSet(m, owner, name, way)).orElse(false);
        way.remove(owner + "." + name);
        return out;
    }

    private boolean isSet(MethodModel initializer, String owner, String name, Set<String> way) {
        Body body = body(initializer, owner, 0);
        boolean set = false;
        for (int k = 0; k < body.code().size(); k++) {
            if (!sets(body.code().get(k), owner, name)) continue;
            if (!isObject(body, k, way)) return false;
            set = true;
        }
        return set;
    }

    /**
     * True if the static method {@code name} never returns null.
     */
    private boolean returnsObject(String owner, String name, MethodTypeDesc type, Set<String> way) {
        ClassModel c = read(owner);
        String descriptor = type.descriptorString(), key = owner + "." + name + descriptor;
        if (c == null || way.size() >= MAX_DEPTH) return false;
        MethodModel m = method(c, name, descriptor).orElse(null);
        if (m == null || !way.add(key)) return false;
        int parameters = type.parameterList().stream().mapToInt(p -> TypeKind.from(p).slotSize()).sum();
        Body body = body(m, owner, parameters);
        boolean returns = false, objects = true;
        for (int k = 0; k < body.code().size() && objects; k++) {
            if (!(body.code().get(k) instanceof ReturnInstruction)) continue;
            returns = true;
            objects = isObject(body, k, way);
        }
        way.remove(key);
        return returns && objects;
    }

    /**
     * True if what is on top of the stack before the instruction {@code at} is certain to be an object: the instruction
     * before it, unless something jumps in between, is what put it there.
     */
    private boolean isObject(Body body, int at, Set<String> way) {
        int k = at - 1;
        while (k >= 0) {
            CodeElement e = body.code().get(k);
            if (e instanceof LabelTarget l && body.targets().contains(l.label())) return false;
            if (e instanceof Instruction && !isCast(e)) break;
            k--;
        }
        if (k < 0) return false;
        return switch (body.code().get(k)) {
            case InvokeInstruction i when i.opcode() == Opcode.INVOKESPECIAL -> i.name().equalsString("<init>");
            case InvokeInstruction i when i.opcode() == Opcode.INVOKESTATIC ->
                    returnsObject(binaryName(i.owner()), i.name().stringValue(), i.typeSymbol(), way);
            case InvokeDynamicInstruction i -> FACTORIES.contains(i.bootstrapMethod().owner().descriptorString());
            case ConstantInstruction.LoadConstantInstruction c -> c.constantValue() instanceof String
                    || c.constantValue() instanceof ClassDesc;
            case NewReferenceArrayInstruction _, NewPrimitiveArrayInstruction _, NewMultiArrayInstruction _ -> true;
            case FieldInstruction f when f.opcode() == Opcode.GETSTATIC -> isSetBefore(body, k, f)
                    && field(binaryName(f.owner()), f.name().stringValue(), way);
            case LoadInstruction l when l.slot() >= body.parameters() -> isAlwaysObject(body, l.slot(), way);
            default -> false;
        };
    }

    /**
     * True if everything that is stored in the local variable {@code slot} is certain to be an object.
     */
    private boolean isAlwaysObject(Body body, int slot, Set<String> way) {
        String key = slot + " of " + System.identityHashCode(body);
        if (way.size() >= MAX_DEPTH || !way.add(key)) return false;
        boolean stored = false, objects = true;
        for (int k = 0; k < body.code().size() && objects; k++) {
            if (!(body.code().get(k) instanceof StoreInstruction s)
                    || s.slot() != slot
                    || s.typeKind() != TypeKind.REFERENCE)
                continue;
            stored = true;
            objects = isObject(body, k, way);
        }
        way.remove(key);
        return stored && objects;
    }

    /**
     * False if {@code read}, at {@code at}, reads a constant of the class that {@code body} initializes before it is set.
     */
    private static boolean isSetBefore(Body body, int at, FieldInstruction read) {
        String owner = binaryName(read.owner());
        return !body.initializer()
                || !owner.equals(body.owner())
                || body.code().subList(0, at).stream().anyMatch(e -> sets(e, owner, read.name().stringValue()));
    }

    private static boolean sets(CodeElement e, String owner, String name) {
        return e instanceof FieldInstruction f
                && f.opcode() == Opcode.PUTSTATIC
                && f.name().equalsString(name)
                && binaryName(f.owner()).equals(owner);
    }

    private static boolean isCast(CodeElement e) {
        return e instanceof TypeCheckInstruction t && t.opcode() == Opcode.CHECKCAST;
    }

    private static String binaryName(ClassEntry c) {
        return c.asInternalName().replace('/', '.');
    }

    private static Optional<MethodModel> method(ClassModel c, String name, String descriptor) {
        return c.methods()
                .stream()
                .filter(m -> m.methodName().equalsString(name)
                        && m.methodType().equalsString(descriptor)
                        && m.flags().has(AccessFlag.STATIC))
                .findFirst();
    }

    private static Body body(MethodModel m, String owner, int parameters) {
        List<CodeElement> code = m.code().map(CodeModel::elementList).orElse(List.of());
        if (code.size() > MAX_ELEMENTS) code = List.of();
        Set<Label> targets = new HashSet<>();
        for (CodeElement e : code) {
            switch (e) {
                case BranchInstruction b -> targets.add(b.target());
                case ExceptionCatch c -> targets.add(c.handler());
                case LookupSwitchInstruction s -> {
                    targets.add(s.defaultTarget());
                    s.cases().forEach(c -> targets.add(c.target()));
                }
                case TableSwitchInstruction s -> {
                    targets.add(s.defaultTarget());
                    s.cases().forEach(c -> targets.add(c.target()));
                }
                default -> {
                }
            }
        }
        return new Body(owner, m.methodName().equalsString("<clinit>"), code, targets, parameters);
    }

    /**
     * The class file of {@code name}, or null if javac has none or it cannot be read.
     */
    private ClassModel read(String name) {
        return classes.computeIfAbsent(name, k -> {
            TypeElement type = ti.elements().getTypeElement(k.replace('$', '.'));
            JavaFileObject file = type == null ? null : ti.elements().getFileObjectOf(type);
            if (file == null || file.getKind() != JavaFileObject.Kind.CLASS) return Optional.empty();
            try (InputStream in = file.openInputStream()) {
                return Optional.of(ClassFile.of().parse(in.readAllBytes()));
            } catch (IOException | IllegalArgumentException e) {
                return Optional.empty();
            }
        }).orElse(null);
    }
}
