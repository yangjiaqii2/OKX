package com.example.quant.news;

/** Score is relative to the evaluated entry direction. */
public record NewsGateResult(String state, int score, String summary, boolean macroWindow) {}
