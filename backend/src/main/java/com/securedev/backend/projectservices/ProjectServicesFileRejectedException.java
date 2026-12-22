package com.securedev.backend.projectservices;

import java.util.List;

/**
 * A services definition was refused. Every problem is a fixed text naming a key or position, never a value
 * (values may be secrets someone pasted by mistake).
 */
public class ProjectServicesFileRejectedException extends RuntimeException {

    private final List<String> problems;

    public ProjectServicesFileRejectedException(List<String> problems) {
        super("Services definition refused: " + problems.size() + " problem(s)");
        this.problems = List.copyOf(problems);
    }

    public List<String> getProblems() {
        return problems;
    }
}
