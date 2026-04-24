public class Palindrome {
    public static boolean isPalindrome(String s) {
        int i = 0;
        int j = s.length() - 1;
        while (i < j) {
            if (s.charAt(i) != s.charAt(j)) {
                return false;
            }
            i = i + 1;
            j = j - 1;
        }
        return true;
    }

    public static void test(String s) {
        System.out.println("\"" + s + "\" -> " + isPalindrome(s));
    }

    public static void main(String[] args) {
        test("racecar");
        test("hello");
        test("a");
        test("");
        test("abba");
        test("abcba");
        test("abcdba");
    }
}
