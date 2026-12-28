import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.stream.*;

/** Checks everything about a patch that can be known without the game. If an output folder is given, all patches are copied there without folders. */
public class CheckPatches{
    static final Set<String> contentTypes = Set.of("item", "block", "bullet", "liquid", "status", "unit", "weather", "sector", "planet", "team", "unitcommand", "unitstance");
    //the game doesn't let patches edit these
    static final Set<String> lockedFields = Set.of("id", "name", "minfo", "stats", "techNode", "techNodes", "unlocked");
    static final Set<String> lockedBlockFields = Set.of("size", "update", "hasItems", "hasLiquids", "hasPower", "lastConfig", "buildType", "configurations", "itemFilter", "liquidFilter", "consumers", "hasConsumers", "consPower");

    record Field(String name, int line, Object value){}

    /** Keeps duplicate names, like the game does. */
    static class JsonObject extends ArrayList<Field>{}

    static class ParseException extends RuntimeException{
        final int line;

        ParseException(String message, int line){
            super(message);
            this.line = line;
        }
    }

    static List<ParseException> errors = new ArrayList<>();

    public static void main(String[] args) throws IOException{
        Path folder = Path.of(args[0]);
        if(!Files.isDirectory(folder)){
            System.out.println("No " + folder + " folder, skipping.");
            return;
        }

        List<Path> files;
        try(Stream<Path> stream = Files.walk(folder)){
            files = stream.filter(f -> Files.isRegularFile(f) && f.toString().matches(".*\\.(json|hjson|json5)")).sorted().toList();
        }

        int failed = 0;
        for(Path file : files){
            check(read(file));
            if(errors.isEmpty()) System.out.println("Passed: " + file);
            else failed++;

            //shows up on the line in the PR
            for(ParseException error : errors){
                System.out.println("::error file=" + file + ",line=" + error.line + "::" + error.getMessage().replace("%", "%25").replace("\r", "%0D").replace("\n", "%0A"));
            }
        }

        System.out.println(files.size() - failed + "/" + files.size() + " patches passed.");
        if(failed > 0) System.exit(1);
        if(args.length > 1) export(folder, files, Path.of(args[1]));
    }

    static String read(Path file) throws IOException{
        return new String(Files.readAllBytes(file), "UTF-8");
    }

    static void export(Path folder, List<Path> files, Path output) throws IOException{
        Files.createDirectories(output);
        for(Path file : files){
            String patch = read(file), name = file.getFileName().toString();
            //patches/silicon/edit.json -> silicon
            Path path = folder.relativize(file);
            if(path.getNameCount() > 1) patch = addCategory(patch, path.getName(0).toString());

            //duo.json, duo1.json, duo2.json
            int dot = name.lastIndexOf('.');
            Path result = output.resolve(name);
            for(int i = 1; Files.exists(result); i++) result = output.resolve(name.substring(0, dot) + i + name.substring(dot));
            Files.write(result, patch.getBytes("UTF-8"));
        }
    }

    /** Does nothing if the patch already has a category. */
    static String addCategory(String patch, String category){
        for(Field field : (JsonObject)new Parser(patch).parse()){
            if(field.name.equals("category")) return patch;
        }

        String line = "category: \"" + category + "\"";
        int start = new Parser(patch).objectStart();
        return start == 0 ? line + "\n" + patch : patch.substring(0, start) + "\n    " + line + patch.substring(start);
    }

    static void check(String patch){
        errors.clear();
        try{
            if(new Parser(patch).parse() instanceof JsonObject json){
                for(Field field : json) checkField(field);
            }else{
                error(1, "A patch must be an object.");
            }
        }catch(ParseException e){
            errors.add(e);
        }catch(RuntimeException | StackOverflowError e){
            error(1, "Invalid syntax: " + e);
        }
    }

    static void checkField(Field field){
        Object value = field.value;
        switch(field.name){
            case "name", "description", "author", "category", "info" -> {
                if(value != null && !(value instanceof String) && !(value instanceof Number)) error(field.line, "'" + field.name + "' must be text.");
            }
            case "priority" -> {
                try{
                    Float.parseFloat(String.valueOf(value));
                }catch(NumberFormatException e){
                    error(field.line, "'priority' must be a number.");
                }
            }
            case "requiredPlanets" -> {}
            default -> checkContent(List.of(), field);
        }
    }

    /** Fields can be nested or separated by dots: block.router.health */
    static void checkContent(List<String> parent, Field field){
        List<String> path = new ArrayList<>(parent);
        path.addAll(List.of(field.name.split("\\.")));

        if(path.isEmpty() || !contentTypes.contains(path.get(0))){
            error(field.line, "Unknown content type '" + (path.isEmpty() ? field.name : path.get(0)) + "'.");
        }else if(path.size() > 2){
            String name = path.get(2);
            if(lockedFields.contains(name) || path.get(0).equals("block") && lockedBlockFields.contains(name)){
                error(field.line, "'" + name + "' cannot be edited.");
            }
        }else if(field.value instanceof JsonObject object){
            for(Field child : object) checkContent(path, child);
        }else{
            error(field.line, "'" + String.join(".", path) + "' must be an object.");
        }
    }

    static void error(int line, String message){
        errors.add(new ParseException(message, line));
    }

    /** Copied from Jval.Hparser in Arc, so that it accepts the same syntax as the game. */
    static class Parser{
        private final char[] buffer;
        private int index, bufferLength;
        private int line;
        private int lineOffset;
        private int current;
        private StringBuilder captureBuffer;
        private int captureStart;
        private int rawStart;
        private boolean escaped;
        private boolean isArray;

        Parser(String string){
            buffer = string.toCharArray();
            bufferLength = buffer.length;
            reset();
        }

        static boolean isWhiteSpace(int ch){
            return ch == ' ' || ch == '\t' || ch == '\n' || ch == '\r';
        }

        void reset(){
            index = lineOffset = current = 0;
            line = 1;
            captureBuffer = null;
            escaped = false;
        }

        /** @return the index after the first brace, or 0 if the root object has no braces. */
        int objectStart(){
            read();
            skipWhiteSpace();
            return current == '{' ? index : 0;
        }

        Object parse(){
            //braces for the root object are optional

            read();
            skipWhiteSpace();

            switch(current){
                case '[':
                case '{':
                    return checkTrailing(readValue());
                default:
                    try{
                        // assume we have a root object without braces
                        return checkTrailing(readObject(true));
                    }catch(Exception exception){
                        // test if we are dealing with a single JSON value instead (true/false/null/num/"")
                        reset();
                        read();
                        skipWhiteSpace();
                        try{
                            return checkTrailing(readValue());
                        }catch(Exception ignored){
                        }
                        throw exception; // throw original error
                    }
            }
        }

        Object checkTrailing(Object v) throws ParseException{
            skipWhiteSpace();
            if(!isEndOfText()) throw error("Extra characters in input: " + current);
            return v;
        }

        private Object readValue(){
            switch(current){
                case '\'':
                case '"':
                    return readString();
                case '[':
                    return readArray();
                case '{':
                    return readObject(false);
                default:
                    return readTfnns();
            }
        }

        private Object readTfnns(){
            int start = index - 1;
            int first = current;
            if(isPunctuatorChar(first))
                throw error("Found a punctuator character '" + (char)first + "' when expecting a quoteless string (check your syntax)");

            while(true){
                read();
                boolean isComment = current == '#' || (current == '/' && (peek() == '/' || peek() == '*'));
                boolean isEol = current < 0 || current == '\r' || current == '\n' || (current == ',' && isArray) || current == ']'  || current == '}' || isComment;
                if(isEol || current == ','){
                    int stop = current < 0 ? index : index - 1; // position of the stopping char, not yet part of the value

                    switch(first){
                        case 'f':
                        case 'n':
                        case 't': {
                            int s = start, e = stop;
                            while(s < e && isTrimChar(buffer[s])) s++;
                            while(e > s && isTrimChar(buffer[e - 1])) e--;
                            int len = e - s;
                            if(len == 5 && regionMatches(s, "false")) return false;
                            if(len == 4 && regionMatches(s, "null")) return null;
                            if(len == 4 && regionMatches(s, "true")) return true;
                            break;
                        }
                        default:
                            if(first == '-' || first >= '0' && first <= '9'){
                                Object n = tryParseNumber(buffer, start, stop, false);
                                if(n != null) return n;
                            }
                    }
                    if(isEol){
                        int end = stop;
                        //remove trailing comma
                        if(end > start && buffer[end - 1] == ',') end--;
                        //trim like String.trim() (<= 0x20), matching original .trim() behavior
                        int s = start, e = end;
                        while(s < e && isTrimChar(buffer[s])) s++;
                        while(e > s && isTrimChar(buffer[e - 1])) e--;
                        return new String(buffer, s, e - s);
                    }
                }
            }
        }

        static Object tryParseNumber(char[] buf, int from, int to, boolean stopAtNext){
            int idx = from, len = to;
            if(idx < len && buf[idx] == '-') idx++;

            if(idx >= len) return null;
            char first = buf[idx++];
            if(!isDigit(first)) return null;

            if(first == '0' && idx < len && isDigit(buf[idx]))
                return null; // leading zero is not allowed

            while(idx < len && isDigit(buf[idx])) idx++;

            // frac
            if(idx < len && buf[idx] == '.'){
                idx++;
                if(idx >= len || !isDigit(buf[idx++])) return null;
                while(idx < len && isDigit(buf[idx])) idx++;
            }

            // exp
            if(idx < len && Character.toLowerCase(buf[idx]) == 'e'){
                idx++;
                if(idx < len && (buf[idx] == '+' || buf[idx] == '-')) idx++;
                if(idx >= len || !isDigit(buf[idx++])) return null;
                while(idx < len && isDigit(buf[idx])) idx++;
            }

            int last = idx;
            while(idx < len && isWhiteSpace(buf[idx])) idx++;

            boolean foundStop = false;
            if(idx < len && stopAtNext){
                char ch = buf[idx];
                if(ch == ',' || ch == '}' || ch == ']' || ch == '#' || ch == '/' && (len > idx + 1 && (buf[idx + 1] == '/' || buf[idx + 1] == '*')))
                    foundStop = true;
            }

            if(idx < len && !foundStop) return null;

            boolean isDecimal = false;
            for(int i = from; i < last; i++){
                char c = buf[i];
                if(c == '.' || c == 'e' || c == 'E'){
                    isDecimal = true;
                    break;
                }
            }

            String str = new String(buf, from, last - from);

            if(!isDecimal){
                try{
                    return Long.parseLong(str);
                }catch(NumberFormatException ignored){
                }
            }

            return Double.parseDouble(str);
        }

        private boolean regionMatches(int off, String kw){
            int n = kw.length();
            for(int i = 0; i < n; i++) if(buffer[off + i] != kw.charAt(i)) return false;
            return true;
        }

        /** Matches String.trim()'s definition (chars <= 0x20), used where the original relied on .trim(). */
        private static boolean isTrimChar(char c){
            return c <= ' ';
        }

        private Object readArray(){
            isArray = true;
            read();
            List<Object> array = new ArrayList<>();
            skipWhiteSpace();
            if(readIf(']')){
                return array;
            }
            while(true){
                skipWhiteSpace();
                array.add(readValue());
                skipWhiteSpace();
                if(readIf(',')) skipWhiteSpace(); // , is optional
                if(readIf(']')) break;
                else if(isEndOfText()) throw error("End of input while parsing an array (did you forget a closing ']'?)");
            }
            isArray = false;
            return array;
        }

        private Object readObject(boolean objectWithoutBraces){
            if(!objectWithoutBraces) read();
            JsonObject object = new JsonObject();
            skipWhiteSpace();
            while(true){
                if(objectWithoutBraces){
                    if(isEndOfText()) break;
                }else{
                    if(isEndOfText()) throw error("End of input while parsing an object (did you forget a closing '}'?)");
                    if(readIf('}')) break;
                }
                int nameLine = line;
                String name = readName();
                skipWhiteSpace();
                if(!readIf(':')){
                    throw expected("':'");
                }
                skipWhiteSpace();
                object.add(new Field(name, nameLine, readValue()));
                skipWhiteSpace();
                if(readIf(',')) skipWhiteSpace(); // , is optional
            }
            return object;
        }

        private String readName(){
            if(current == '"' || current == '\'') return readStringInternal(false);

            StringBuilder name = new StringBuilder();
            int space = -1, start = index;
            while(true){
                if(current == ':'){
                    if(name.length() == 0) throw error("Found ':' but no key name (for an empty key name use quotes)");
                    else if(space >= 0 && space != name.length()){
                        index = start + space;
                        throw error("Found whitespace in your key name (use quotes to include)");
                    }
                    return name.toString();
                }else if(isWhiteSpace(current)){
                    if(space < 0) space = name.length();
                }else if(current < ' '){
                    throw error("Name is not closed");
                }else if(isPunctuatorChar(current)){
                    throw error("Found '" + (char)current + "' where a key name was expected (check your syntax or use quotes if the key name includes {}[],: or whitespace)");
                }else name.append((char)current);
                read();
            }
        }

        private String readMlString(){

            // Parse a multiline string value.
            StringBuilder sb = new StringBuilder();
            int triple = 0;

            // we are at '''
            int indent = index - lineOffset - 4;

            // skip white/to (newline)
            while(true){
                if(isWhiteSpace(current) && current != '\n') read();
                else break;
            }
            if(current == '\n'){
                read();
                skipIndent(indent);
            }

            // When parsing for string values, we must look for " and \ characters.
            while(true){
                if(current < 0) throw error("Bad multiline string");
                else if(current == '\''){
                    triple++;
                    read();
                    if(triple == 3){
                        if(sb.charAt(sb.length() - 1) == '\n') sb.deleteCharAt(sb.length() - 1);

                        return sb.toString();
                    }else continue;
                }else{
                    while(triple > 0){
                        sb.append('\'');
                        triple--;
                    }
                }
                if(current == '\n'){
                    sb.append('\n');
                    read();
                    skipIndent(indent);
                }else{
                    if(current != '\r') sb.append((char)current);
                    read();
                }
            }
        }

        private void skipIndent(int indent){
            while(indent-- > 0){
                if(isWhiteSpace(current) && current != '\n') read();
                else break;
            }
        }

        private Object readString(){
            return readStringInternal(true);
        }

        private String readStringInternal(boolean allowML){
            // callees make sure that (current=='"' || current=='\'')
            int exitCh = current;
            read();
            startCapture();
            while(current >= 0 && current != exitCh){
                if(current == '\\') readEscape();
                else read();
            }
            String string = endCapture();
            read();

            if(allowML && exitCh == '\'' && current == '\'' && string.length() == 0){
                // ''' indicates a multiline string
                read();
                return readMlString();
            }else return string;
        }

        private void startCapture(){
            captureStart = index - 1; // current already holds buffer[index-1]
            rawStart = captureStart;
            escaped = false;
        }

        private void readEscape(){
            // flush the raw (unescaped) run seen so far, up to this backslash
            int backslashPos = index - 1;
            if(captureBuffer == null) captureBuffer = new StringBuilder(32);
            captureBuffer.append(buffer, rawStart, backslashPos - rawStart);
            escaped = true;

            read(); // consume '\', current -> escape designator
            switch(current){
                case '"':
                case '\'':
                case '#':
                case '/':
                case '\\':
                    captureBuffer.append((char)current);
                    break;
                case 'b':
                    captureBuffer.append('\b');
                    break;
                case 'f':
                    captureBuffer.append('\f');
                    break;
                case 'n':
                    captureBuffer.append('\n');
                    break;
                case 'r':
                    captureBuffer.append('\r');
                    break;
                case 't':
                    captureBuffer.append('\t');
                    break;
                case 'u':
                    char[] hexChars = new char[4];
                    for(int i = 0; i < 4; i++){
                        read();
                        if(!isHexDigit()){
                            throw expected("hexadecimal digit");
                        }
                        hexChars[i] = (char)current;
                    }
                    captureBuffer.append((char)Integer.parseInt(new String(hexChars), 16));
                    break;
                default:
                    throw expected("valid escape sequence");
            }
            read(); // advance past the escape sequence
            rawStart = index - 1; // next raw run starts here
        }

        private String endCapture(){
            int end = index - 1; // current is exitCh (or -1 on unterminated input, pre-existing edge case)
            String result;
            if(escaped){
                captureBuffer.append(buffer, rawStart, end - rawStart);
                result = captureBuffer.toString();
                captureBuffer.setLength(0); // reuse the builder for the next escaped string, if any
            }else{
                result = new String(buffer, captureStart, end - captureStart); // single copy, common case
            }
            return result;
        }

        private static boolean isDigit(char ch){
            return ch >= '0' && ch <= '9';
        }

        static boolean isPunctuatorChar(int c){
            return c == '{' || c == '}' || c == '[' || c == ']' || c == ',' || c == ':';
        }

        private boolean readIf(char ch){
            if(current != ch){
                return false;
            }
            read();
            return true;
        }

        private void skipWhiteSpace(){
            while(!isEndOfText()){
                while(isWhiteSpace()) read();
                if(current == '#' || current == '/' && peek() == '/'){
                    do{
                        read();
                    }while(current >= 0 && current != '\n');
                }else if(current == '/' && peek() == '*'){
                    read();
                    do{
                        read();
                    }while(current >= 0 && !(current == '*' && peek() == '/'));
                    read();
                    read();
                }else break;
            }
        }

        private void read(){
            if(current == '\n'){ line++; lineOffset = index; }
            current = index < bufferLength ? buffer[index++] : -1;
        }

        private int peek(int idx){
            int p = index + idx;
            return p < bufferLength ? buffer[p] : -1;
        }

        private int peek(){
            return peek(0);
        }

        private ParseException expected(String expected){
            if(isEndOfText()){
                return error("Unexpected end of input");
            }
            return error("Expected " + expected);
        }

        private ParseException error(String message){
            int column = index - lineOffset;
            return new ParseException(message + " at " + line + ":" + (column - 1), line);
        }

        private boolean isWhiteSpace(){
            return isWhiteSpace((char)current);
        }

        private boolean isHexDigit(){
            return current >= '0' && current <= '9'
            || current >= 'a' && current <= 'f'
            || current >= 'A' && current <= 'F';
        }

        private boolean isEndOfText(){
            return current == -1;
        }
    }
}
