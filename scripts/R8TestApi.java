import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;

/** Preserves the JVM API used across the app/test APK boundary, without package-wide keeps. */
class R8TestApi {
    record Ref(int kind, String owner, String name, String descriptor) {}
    record Api(List<String> parents, Set<String> methods, Set<String> fields,
               List<String> classes, List<Ref> references) {}
    static final Map<String, Api> app = new TreeMap<>();
    static final Map<String, Api> tests = new TreeMap<>();
    static final Map<String, SortedSet<String>> rules = new TreeMap<>();

    public static void main(String[] args) throws Exception {
        for (String path : Files.readAllLines(Path.of(args[0]))) readPath(Path.of(path), app);
        for (String path : Files.readAllLines(Path.of(args[1]))) readPath(Path.of(path), tests);
        tests.keySet().removeAll(app.keySet());
        for (Api test : tests.values()) {
            test.classes.forEach(R8TestApi::keepClass);
            test.parents.forEach(R8TestApi::keepClass);
            for (Ref ref : test.references) {
                keepClass(ref.owner);
                for (String owner : resolve(ref.owner, ref.name + ref.descriptor, ref.kind == 9, new HashSet<>())) {
                    if (app.containsKey(owner)) keepMember(owner, ref);
                }
            }
            // A test fake may override an app method without calling its superclass.
            for (String method : test.methods) {
                if (method.startsWith("<")) continue;
                for (String parent : test.parents) {
                    for (String owner : resolve(parent, method, false, new HashSet<>())) {
                        if (app.containsKey(owner)) {
                            int split = method.indexOf('(');
                            keepMember(owner, new Ref(10, owner, method.substring(0, split), method.substring(split)));
                        }
                    }
                }
            }
        }
        Path output = Path.of(args[2]);
        Files.createDirectories(output.getParent());
        try (PrintWriter writer = new PrintWriter(Files.newBufferedWriter(output))) {
            writer.println("# Generated from test bytecode. Only the minified instrumentation variant uses these rules.");
            for (var entry : rules.entrySet()) {
                writer.println("-keep,includedescriptorclasses class " + entry.getKey().replace('/', '.') + " {");
                for (String member : entry.getValue()) writer.println("    " + member);
                writer.println("}");
            }
        }
        System.out.println("Test APK boundary: " + rules.size() + " app classes, " +
            rules.values().stream().mapToInt(Set::size).sum() + " exact members");
    }

    static Set<String> resolve(String owner, String member, boolean field, Set<String> visited) {
        if (!visited.add(owner)) return Set.of();
        Api api = app.getOrDefault(owner, tests.get(owner));
        if (api == null) return Set.of();
        if ((field ? api.fields : api.methods).contains(member)) return Set.of(owner);
        if (member.startsWith("<init>")) return Set.of();
        Set<String> found = new TreeSet<>();
        for (String parent : api.parents) found.addAll(resolve(parent, member, field, visited));
        return found;
    }

    static void keepClass(String name) {
        if (name.startsWith("[")) {
            int start = name.indexOf('L');
            if (start < 0) return;
            name = name.substring(start + 1, name.length() - 1);
        }
        if (app.containsKey(name)) rules.computeIfAbsent(name, key -> new TreeSet<>());
    }

    static void keepMember(String owner, Ref ref) {
        keepClass(owner);
        int[] offset = {0};
        String member;
        if (ref.kind == 9) {
            member = type(ref.descriptor, offset) + " " + ref.name;
        } else {
            List<String> parameters = new ArrayList<>();
            offset[0]++; // '('
            while (ref.descriptor.charAt(offset[0]) != ')') parameters.add(type(ref.descriptor, offset));
            offset[0]++;
            String result = type(ref.descriptor, offset);
            member = (ref.name.equals("<init>") ? "" : result + " ") + ref.name + "(" + String.join(",", parameters) + ")";
        }
        rules.get(owner).add(member + ";");
    }

    static String type(String descriptor, int[] offset) {
        char tag = descriptor.charAt(offset[0]++);
        return switch (tag) {
            case '[' -> type(descriptor, offset) + "[]";
            case 'L' -> {
                int end = descriptor.indexOf(';', offset[0]);
                String name = descriptor.substring(offset[0], end).replace('/', '.');
                offset[0] = end + 1;
                yield name;
            }
            case 'V' -> "void"; case 'Z' -> "boolean"; case 'B' -> "byte";
            case 'C' -> "char"; case 'S' -> "short"; case 'I' -> "int";
            case 'J' -> "long"; case 'F' -> "float"; case 'D' -> "double";
            default -> throw new IllegalArgumentException("Bad JVM descriptor: " + descriptor);
        };
    }

    static void readPath(Path path, Map<String, Api> destination) throws IOException {
        if (Files.isDirectory(path)) {
            try (var files = Files.walk(path)) {
                for (Path file : files.filter(p -> p.toString().endsWith(".class")).toList()) {
                    try (InputStream input = Files.newInputStream(file)) { readClass(input, destination); }
                }
            }
        } else if (path.toString().endsWith(".jar") || path.toString().endsWith(".aar")) {
            try (InputStream input = Files.newInputStream(path)) { readArchive(input, destination); }
        }
    }

    static void readArchive(InputStream input, Map<String, Api> destination) throws IOException {
        try (ZipInputStream zip = new ZipInputStream(input)) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                if (entry.getName().startsWith("META-INF/versions/")) continue;
                if (entry.getName().endsWith(".class")) readClass(new ByteArrayInputStream(zip.readAllBytes()), destination);
                else if (entry.getName().endsWith(".jar")) readArchive(new ByteArrayInputStream(zip.readAllBytes()), destination);
            }
        }
    }

    static void readClass(InputStream stream, Map<String, Api> destination) throws IOException {
        DataInputStream input = new DataInputStream(stream);
        if (input.readInt() != 0xCAFEBABE) throw new IOException("Invalid class file");
        input.readInt(); // minor/major version
        int count = input.readUnsignedShort();
        int[] tags = new int[count];
        Object[] pool = new Object[count];
        for (int i = 1; i < count; i++) {
            tags[i] = input.readUnsignedByte();
            switch (tags[i]) {
                case 1 -> pool[i] = input.readUTF();
                case 3, 4 -> input.skipNBytes(4);
                case 5, 6 -> { input.skipNBytes(8); i++; }
                case 7, 8, 16, 19, 20 -> pool[i] = input.readUnsignedShort();
                case 9, 10, 11, 12, 17, 18 -> pool[i] = new int[]{input.readUnsignedShort(), input.readUnsignedShort()};
                case 15 -> input.skipNBytes(3);
                default -> throw new IOException("Unknown constant-pool tag " + tags[i]);
            }
        }
        input.readUnsignedShort(); // access flags
        String name = className(pool, input.readUnsignedShort());
        int superclass = input.readUnsignedShort();
        List<String> parents = new ArrayList<>();
        if (superclass != 0) parents.add(className(pool, superclass));
        int interfaces = input.readUnsignedShort();
        for (int i = 0; i < interfaces; i++) parents.add(className(pool, input.readUnsignedShort()));
        Set<String> fields = members(input, pool);
        Set<String> methods = members(input, pool);
        List<String> classes = new ArrayList<>();
        List<Ref> references = new ArrayList<>();
        for (int i = 1; i < count; i++) {
            if (tags[i] == 7) classes.add(className(pool, i));
            if (tags[i] >= 9 && tags[i] <= 11) {
                int[] ref = (int[]) pool[i];
                int[] member = (int[]) pool[ref[1]];
                references.add(new Ref(tags[i], className(pool, ref[0]), (String) pool[member[0]], (String) pool[member[1]]));
            }
        }
        destination.put(name, new Api(parents, methods, fields, classes, references));
    }

    static String className(Object[] pool, int index) { return (String) pool[(Integer) pool[index]]; }

    static Set<String> members(DataInputStream input, Object[] pool) throws IOException {
        Set<String> members = new HashSet<>();
        int count = input.readUnsignedShort();
        for (int i = 0; i < count; i++) {
            input.readUnsignedShort(); // access flags
            String name = (String) pool[input.readUnsignedShort()];
            String descriptor = (String) pool[input.readUnsignedShort()];
            members.add(name + descriptor);
            int attributes = input.readUnsignedShort();
            for (int j = 0; j < attributes; j++) {
                input.readUnsignedShort();
                input.skipNBytes(Integer.toUnsignedLong(input.readInt()));
            }
        }
        return members;
    }
}
