package com.securedev.backend.testgate;

import java.util.List;

/** Feature T: a test definition with problems (key names and positions only, never values). */
public class TestDefinitionRejectedException extends RuntimeException {

    private final List<String> problems;

    public TestDefinitionRejectedException(List<String> problems) {
        super("Test definition refused: " + problems.size() + " problem(s)");
        this.problems = List.copyOf(problems);
    }

    public List<String> getProblems() {
        return problems;
    }
}
