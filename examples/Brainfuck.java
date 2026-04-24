public class Brainfuck {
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
                System.out.println(tape[d]);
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
        // Build BF program: ++++++++[>+++++++++<-]>.+++++++++++++++++++++++++++++++++.
        // Meaning: 8 * 9 = 72 ('H'), then +33 = 105 ('i')... but simpler:
        // We'll just compute 72 then 73 (H, I).
        //   ++++++++            cell0 = 8
        //   [>+++++++++<-]      cell1 = 8 * 9 = 72
        //   >.                  move to cell1, print 72
        //   +.                  73, print
        int[] prog = new int[64];
        int i = 0;
        i = repeat(prog, i, 43, 8);    // ++++++++
        i = put(prog, i, 91);          // [
        i = put(prog, i, 62);          // >
        i = repeat(prog, i, 43, 9);    // +++++++++
        i = put(prog, i, 60);          // <
        i = put(prog, i, 45);          // -
        i = put(prog, i, 93);          // ]
        i = put(prog, i, 62);          // >
        i = put(prog, i, 46);          // .
        i = put(prog, i, 43);          // +
        i = put(prog, i, 46);          // .

        System.out.println("BF output (ASCII codes):");
        run(prog, i);
    }
}
