package com.acme.broken;

public class BrokenSyntax {

    public String beforeError(String input) {
        return input;
    }

    public void corrupted() {
        int broken = ;
    }

    public int afterError(int count) {
        return count + 1;
    }
}
