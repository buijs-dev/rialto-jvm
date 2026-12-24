package example.syntax;

import dev.buijs.rialto.annotations.Entity;
import dev.buijs.rialto.annotations.Identity;
import dev.buijs.rialto.annotations.Length;
import dev.buijs.rialto.annotations.ValueObject;

import java.io.Serializable;
import java.lang.annotation.ElementType;
import java.lang.annotation.Target;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;

import static java.util.Objects.requireNonNull;

/**
 * Java as it is written around and in annotated records: every form here reads, and what the exporter does not need
 * is read past.
 *
 * @param id the identity
 */
@Entity
public record Syntax<T extends Comparable<T> & Serializable>(
    @Identity UUID id,
    @Length(maxLength = Syntax.MAX) String name,
    @Length(maxLength = Limits.CODE + 1) String code
) implements Serializable, Comparable<Syntax<T>> {
    static final int MAX = 0x50;
    static final String TEXT = """
        A text block with "quotes", {braces}, \t escapes \
        and a joined line; // not a comment
        """;
    static final String ESCAPED = "A\101 /* not a comment */ \"";
    static final char QUOTE = '"';
    static final char BRACE = '{';
    static final char APOSTROPHE = '\'';
    static final long BIG = 1_000_000L;
    static final double SMALL = 1.5e-3;
    static final int[] PRIMES = {2, 3, 5};
    static final List<String> NAMES = List.of("a", "b");
    static final Function<String, Integer> LENGTH = s -> {
        return s.length();
    };
    static final Runnable TASK = new Runnable() {
        @Override
        public void run() {
            System.out.println("{");
        }
    };
    private static final Map<String, List<Integer>> CACHE = new HashMap<String, List<Integer>>();
    static final Map.Entry<?, ?>[] ENTRIES = new Map.Entry<?, ?>[3];
    static final boolean CHECK = CACHE instanceof Map<?, ?>;
    static final List<String> ANNOTATED = new ArrayList<java.lang.@Size(max = 1) String>();

    static {
        CACHE.put("a", new ArrayList<>());
    }

    public Syntax {
        requireNonNull(id);
        if (name.length() > MAX) {
            throw new IllegalArgumentException("too long: " + name);
        }
    }

    public Syntax(UUID id) {
        this(id, "unnamed", "c");
    }

    @Override
    public int compareTo(Syntax<T> other) {
        return name.compareTo(other.name);
    }

    public <R> R apply(Function<? super Syntax<T>, ? extends R> function) {
        return function.apply(this);
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    public String describe(Object value) {
        return switch (value) {
            case Integer i when i > 0 -> "positive " + i;
            case String s -> "text " + s.length();
            case int[] array -> "array of " + array.length;
            default -> {
                Supplier<String> lazy = () -> String.valueOf(value);
                yield lazy.get();
            }
        };
    }

    public List<String> generic() {
        return List.<String>of(name, code);
    }

    int legacy()[] {
        return new int[] {1, 2, 3};
    }

    static <E> @Maybe E first(List<E> list) {
        return list.isEmpty() ? null : list.get(0);
    }

    @java.lang.Deprecated
    private static boolean compare(int a, int b) {
        return a < b && b > a || a >> 1 >= b >>> 2;
    }

    /* A block comment, /* which does not nest. */
    enum Mode {
        FAST("f") {
            @Override
            String label() {
                return "fast";
            }
        },
        SLOW("s");

        private final String code;

        Mode(String code) {
            this.code = code;
        }

        String label() {
            return code;
        }
    }

    sealed interface Node permits Leaf, Branch {}

    record Leaf(int value) implements Node {}

    static non-sealed class Branch implements Node {
        final List<Node> children = new ArrayList<>();
        final Map<String, String> sizes = new HashMap<@Size(max = 1) String, String>(), more = Map.of();
        int annotated @Size [] = null, other;

        int legacyAnnotated() @Size [] {
            return null;
        }
    }

    record Args(String... values) {}

    @Target(ElementType.TYPE_USE)
    @interface Size {
        int max() default 0;
    }

    @Target(ElementType.TYPE_USE)
    @interface Maybe {}

    @FunctionalInterface
    interface Callback {
        void call() throws Exception;
    }

    @interface Marker {
        String value() default "";

        int[] numbers() default {1, 2};

        Class<?> type() default Object.class;
    }
}

interface Limits {
    int CODE = 7;
}

@ValueObject
record After(String label) {}
