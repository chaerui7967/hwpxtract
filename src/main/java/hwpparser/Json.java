package hwpparser;

/** 의존성 없이 JSON을 쓰는 작은 도구. 한글은 그대로 쓰고, 제어 문자·따옴표·역슬래시만 이스케이프한다. */
public final class Json {

    private Json() {
    }

    public static String quote(String s) {
        StringBuilder sb = new StringBuilder(s.length() + 2);
        sb.append('"');
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            switch (ch) {
                case '"': sb.append("\\\""); break;
                case '\\': sb.append("\\\\"); break;
                case '\n': sb.append("\\n"); break;
                case '\r': sb.append("\\r"); break;
                case '\t': sb.append("\\t"); break;
                case '\b': sb.append("\\b"); break;
                case '\f': sb.append("\\f"); break;
                default:
                    // 제어 문자와 짝 없는 서로게이트(깨진 글자)는 역슬래시-u 형식으로 -- 그래야 파일이 올바른 UTF-8로 남는다
                    if (ch < 0x20 || (Character.isSurrogate(ch) && !pairedSurrogate(s, i))) {
                        sb.append(String.format("\\u%04x", (int) ch));
                    } else {
                        sb.append(ch);
                    }
            }
        }
        return sb.append('"').toString();
    }

    private static boolean pairedSurrogate(String s, int i) {
        char ch = s.charAt(i);
        if (Character.isHighSurrogate(ch)) {
            return i + 1 < s.length() && Character.isLowSurrogate(s.charAt(i + 1));
        }
        return i > 0 && Character.isHighSurrogate(s.charAt(i - 1));
    }

    /** JSON 작성기. pretty면 들여쓰기 2칸. */
    public static final class Writer {
        private final StringBuilder sb = new StringBuilder();
        private final boolean pretty;
        private int depth;
        private boolean first = true;
        private boolean afterName;

        public Writer(boolean pretty) {
            this.pretty = pretty;
        }

        private void newline() {
            if (pretty) {
                sb.append('\n');
                for (int i = 0; i < depth; i++) {
                    sb.append("  ");
                }
            }
        }

        private void sep() {
            if (afterName) {
                afterName = false;
                return;
            }
            if (!first) {
                sb.append(',');
            }
            if (depth > 0) {
                newline();
            }
            first = false;
        }

        private Writer open(char ch) {
            sep();
            sb.append(ch);
            depth++;
            first = true;
            return this;
        }

        private Writer close(char ch) {
            depth--;
            if (!first) {
                newline();
            }
            sb.append(ch);
            first = false;
            return this;
        }

        public Writer beginObject() { return open('{'); }
        public Writer endObject() { return close('}'); }
        public Writer beginArray() { return open('['); }
        public Writer endArray() { return close(']'); }

        public Writer name(String name) {
            sep();
            sb.append(quote(name)).append(pretty ? ": " : ":");
            afterName = true;
            return this;
        }

        public Writer value(String v) {
            sep();
            sb.append(v == null ? "null" : quote(v));
            return this;
        }

        public Writer value(long v) {
            sep();
            sb.append(v);
            return this;
        }

        public Writer value(boolean v) {
            sep();
            sb.append(v);
            return this;
        }

        public Writer nullValue() {
            sep();
            sb.append("null");
            return this;
        }

        @Override
        public String toString() {
            return sb.toString();
        }
    }
}
