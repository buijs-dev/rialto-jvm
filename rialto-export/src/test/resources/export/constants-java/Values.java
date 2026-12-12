package values;

// Constants as javac computes them: JavaFixturesCompileTest holds what the export reads to the class files.
public class Values {
    static final char LETTER = 65;
    static final double WIDENED = 1;
    static final String WIDENED_TEXT = "" + WIDENED;
    static final int CHAR_PLUS = 'A' + 1;
    static final byte SMALL = 10;
    static final int SMALLS = SMALL + SMALL;
    static final float FLOAT = 1;
    static final String FLOAT_TEXT = "" + FLOAT;
    static final long CHAR_LONG = 'A';
    static final int MINUS_CHAR = -'A';
    static final int PLUS_CHAR = +'A';
    static final String TEXT_FIRST = "a" + 'b' + 1;
    static final String CHARS_FIRST = 'a' + 'b' + "c";
    static final String NUMBER_FIRST = 1 + "a";
    static final String BOOLEAN_TEXT = true + "a";
    static final String ALL_TEXT = "x" + true + 'c' + 1L;
    static final double INFINITE = 1.0 / 0;
    static final double NAN = 0.0 / 0;
    static final double NEGATIVE_ZERO = -0.0;
    static final float FLOAT_NEGATIVE_ZERO = -0.0f;
    static final int OVERFLOW = 0x7fffffff + 1;
    static final int LEAST = -2147483648;
    static final long LEAST_LONG = -9223372036854775808L;
    static final int DIVIDED_LEAST = -2147483648 / -1;
    static final long DIVIDED_LEAST_LONG = -9223372036854775808L / -1;
    static final long MULTIPLIED = 3000000000L * 3;
    static final Integer BOXED = 5;
    static final String WITH_NULL = "a" + null;
    static final String TENTHS_TEXT = "" + 0.1f + 0.2f;
    static final String FLOAT_TENTHS = "" + (0.1f + 0.2f);
    static final String DOUBLE_TENTHS = "" + (0.1 + 0.2);
    static final char NEXT = 'a' + 1;
    static final short CHAR_SHORT = 'a';
    static final String MIXED_TEXT = "" + LETTER + CHAR_SHORT + SMALL;
    static final int HEX = 0xFFFFFFFF;
    static final long HEX_LONG = 0xFFFFFFFF;
    static final double SUBNORMAL = 1e-320;
    static final String LARGE_TEXT = "" + 1e21 + " " + 1e-4 + " " + 100.0f;
    static final int[] ARRAY = {1, 2};
    static final int ORDER = 7 / 2 * -1 % 3;
    static final float FLOAT_REMAINDER = 1.5f % 1;
    static final double FLOAT_INT = 16777217 + 1.0f;
    static final float LONG_FLOAT = 9007199254740993L * 1.0f;
    static final double LONG_DOUBLE = 9007199254740993L + 0.0;
    static final int CHARS = 'a' + 'b';
    static final char CHAR_MAX = 65535;
    static final byte BYTE_MIN = -128;
    static final short SHORT_FROM_BYTE = SMALL;
    static final float FLOAT_FROM_CHAR = 'A';
    static final double DOUBLE_FROM_FLOAT = 0.1f;
    static final long LONG_FROM_SHORT = CHAR_SHORT;
    static final boolean YES = true;
    static final int BY_ZERO = 1 / 0;
    static final long REMAINDER_ZERO = 1L % 0;

    public interface Limits {
        int MAX = 80;
        String NAME = "limits" + MAX;
    }

    static class Nested implements Limits {
        static final int TWICE = MAX * 2;
    }
}
