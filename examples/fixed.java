class Demo {
    boolean same(String first, String second) {
        return first.equals(second);
    }

    void scan(int[] values) {
        int i = 0;
        while (i <= values.length) {
            System.out.println(values[i]);
            if (i == 2) {
                i = i + 1;
            }
            i = i + 1;
        }
    }
}
