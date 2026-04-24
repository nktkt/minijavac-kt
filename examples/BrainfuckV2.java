public class BrainfuckV2 {
    public static int matchForward(int[] prog, int start) {
        int depth = 1;
        int p = start + 1;
        while (depth > 0) {
            if (prog[p] == 91) {
                depth = depth + 1;
            } else if (prog[p] == 93) {
                depth = depth - 1;
            }
            if (depth > 0) {
                p = p + 1;
            }
        }
        return p;
    }

    public static int matchBackward(int[] prog, int start) {
        int depth = 1;
        int p = start - 1;
        while (depth > 0) {
            if (prog[p] == 93) {
                depth = depth + 1;
            } else if (prog[p] == 91) {
                depth = depth - 1;
            }
            if (depth > 0) {
                p = p - 1;
            }
        }
        return p;
    }

    public static void run(int[] prog, int plen) {
        int[] tape = new int[256];
        int p = 0;
        int d = 0;
        while (p < plen) {
            int c = prog[p];
            if (c == 62) {
                d = d + 1;
            } else if (c == 60) {
                d = d - 1;
            } else if (c == 43) {
                tape[d] = tape[d] + 1;
            } else if (c == 45) {
                tape[d] = tape[d] - 1;
            } else if (c == 46) {
                System.out.print((char) tape[d]);
            } else if (c == 91) {
                if (tape[d] == 0) {
                    p = matchForward(prog, p);
                }
            } else if (c == 93) {
                if (tape[d] != 0) {
                    p = matchBackward(prog, p);
                }
            }
            p = p + 1;
        }
    }

    public static int appendBf(int[] prog, int i, String src) {
        // src is a literal built from char concatenations; we emit one char at a time below.
        return i;
    }

    public static int put(int[] prog, int i, int ch) {
        prog[i] = ch;
        return i + 1;
    }

    public static int repeat(int[] prog, int i, int ch, int times) {
        int k = 0;
        while (k < times) {
            prog[i] = ch;
            i = i + 1;
            k = k + 1;
        }
        return i;
    }

    public static void main(String[] args) {
        // "Hi!\n" = 72, 105, 33, 10
        // BF program: set 4 cells to each value and print them.
        //   For H (72):  ++++++++[>+++++++++<-]>.   (8 * 9)
        //   For i (105): +.+.+.+. ... etc.  Simpler: reset cell and rebuild each time.
        //
        // Use the classic "Hello" pattern but shorter for "Hi!\n":
        //   ++++++++++[>+++++++>++++++++++>++++>+<<<<-]>++.>+.>---.>.
        //   Source:
        //    10 * [ cell1+=7, cell2+=10, cell3+=4, cell4+=1 ] = 70, 100, 40, 10
        //    cell1+2 = 72 'H', cell2+5 = 105 'i', cell3-7 = 33 '!', cell4 = 10 '\n'
        int[] prog = new int[256];
        int i = 0;
        i = repeat(prog, i, 43, 10);   // ++++++++++
        i = put(prog, i, 91);          // [
        i = put(prog, i, 62);          // >
        i = repeat(prog, i, 43, 7);    // +++++++
        i = put(prog, i, 62);          // >
        i = repeat(prog, i, 43, 10);   // ++++++++++
        i = put(prog, i, 62);          // >
        i = repeat(prog, i, 43, 4);    // ++++
        i = put(prog, i, 62);          // >
        i = put(prog, i, 43);          // +
        i = put(prog, i, 60);          // <
        i = put(prog, i, 60);          // <
        i = put(prog, i, 60);          // <
        i = put(prog, i, 60);          // <
        i = put(prog, i, 45);          // -
        i = put(prog, i, 93);          // ]
        i = put(prog, i, 62);          // >
        i = put(prog, i, 43);          // +
        i = put(prog, i, 43);          // +
        i = put(prog, i, 46);          // . ('H' = 72)
        i = put(prog, i, 62);          // >
        i = put(prog, i, 43);          // +
        i = put(prog, i, 43);          // +
        i = put(prog, i, 43);          // +
        i = put(prog, i, 43);          // +
        i = put(prog, i, 43);          // +
        i = put(prog, i, 46);          // . ('i' = 105)
        i = put(prog, i, 62);          // >
        i = put(prog, i, 45);          // -
        i = put(prog, i, 45);          // -
        i = put(prog, i, 45);          // -
        i = put(prog, i, 45);          // -
        i = put(prog, i, 45);          // -
        i = put(prog, i, 45);          // -
        i = put(prog, i, 45);          // -
        i = put(prog, i, 46);          // . ('!' = 33)
        i = put(prog, i, 62);          // >
        i = put(prog, i, 46);          // . ('\n' = 10)
        run(prog, i);
    }
}
