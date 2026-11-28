package com.tagkit.kit;

import org.junit.Assert;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public class OutputParserTest {

    /** Records what the parser reports, one entry per call, in order. */
    private static final class Recorder implements OutputParser.Sink {
        final List<String> events = new ArrayList<>();
        @Override public void headline(String text) { events.add("headline:" + text); }
        @Override public void line(String text) { events.add("line:" + text); }
        @Override public void progress(String text) { events.add("progress:" + text); }
        @Override public void percent(int percent) { events.add("percent:" + percent); }
    }

    private static Recorder parse(OutputParser[] parserOut, String... chunks) {
        Recorder recorder = new Recorder();
        OutputParser parser = new OutputParser(recorder);
        for (String chunk : chunks) {
            byte[] bytes = chunk.getBytes(StandardCharsets.UTF_8);
            parser.feed(bytes, 0, bytes.length);
        }
        parser.finish();
        if (parserOut != null) parserOut[0] = parser;
        return recorder;
    }

    @Test
    public void headlinesAreReportedAndKeptInTheLog() {
        Recorder r = parse(null, "==> Updating the base system\nReading package lists...\n");
        Assert.assertEquals(Arrays.asList(
            "headline:Updating the base system",
            "line:==> Updating the base system",
            "line:Reading package lists..."), r.events);
    }

    @Test
    public void errorCodeIsTakenFromTheMarkerAndNotLogged() {
        OutputParser[] parser = new OutputParser[1];
        Recorder r = parse(parser, "E: Unable to locate package nope\n@@error apt\n");
        Assert.assertEquals("apt", parser[0].errorCode());
        Assert.assertEquals(Arrays.asList("line:E: Unable to locate package nope"), r.events);
    }

    @Test
    public void noMarkerMeansNoErrorCode() {
        OutputParser[] parser = new OutputParser[1];
        parse(parser, "all good\n");
        Assert.assertNull(parser[0].errorCode());
    }

    @Test
    public void aLineSplitAcrossReadsIsOneLine() {
        Recorder r = parse(null, "==> Down", "loading 2.1.332\n@@er", "ror net");
        Assert.assertEquals(Arrays.asList("headline:Downloading 2.1.332", "line:==> Downloading 2.1.332"), r.events);
    }

    @Test
    public void carriageReturnProgressIsShownButNotLogged() {
        // what curl's progress bar writes: the same line again and again, then a line end
        Recorder r = parse(null, "\r###            12.5%", "\r########       50.0%\r############## 100.0%\ndone\n");
        Assert.assertEquals(Arrays.asList(
            "percent:12", "progress:###            12.5%",
            "percent:50", "progress:########       50.0%",
            "percent:100", "line:############## 100.0%",
            "line:done"), r.events);
    }

    @Test
    public void windowsLineEndIsAnOrdinaryLineEnd() {
        Recorder r = parse(null, "one\r\ntwo\r", "\nthree\n");
        Assert.assertEquals(Arrays.asList("line:one", "line:two", "line:three"), r.events);
    }

    @Test
    public void colourCodesAndBlankLinesAreDropped() {
        Recorder r = parse(null, "\u001B[1;32m==> Installing\u001B[0m\n\n   \nnext\n");
        Assert.assertEquals(Arrays.asList("headline:Installing", "line:==> Installing", "line:next"), r.events);
    }

    @Test
    public void aNumberAbove100IsNotAPercentage() {
        Recorder r = parse(null, "speed 250%\n");
        Assert.assertEquals(Arrays.asList("line:speed 250%"), r.events);
    }

    @Test
    public void aLastLineWithoutLineEndIsNotLost() {
        Recorder r = parse(null, "first\nlast");
        Assert.assertEquals(Arrays.asList("line:first", "line:last"), r.events);
    }

}
