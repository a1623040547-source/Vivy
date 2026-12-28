package app.vivy.android;

import java.util.List;

final class AnswerBlocksTest {
    public static void main(String[] args) {
        AnswerBlocks live = new AnswerBlocks();
        String lead = "x".repeat(748);
        String table = lead+"a|b\n--|--\n1|2\n";
        String code = "```\n"+"line\n".repeat(210)+"```\n";
        String body = table + code + "next\n".repeat(210);
        for (String text : List.of(body, "replacement", body.repeat(4))) {
            for (int i = 0; i <= text.length(); i += 23) {
                String prefix = text.substring(0,i);
                List<String> parts = live.split(prefix);
                if (!String.join("", parts).equals(prefix) || !parts.equals(new AnswerBlocks().split(prefix)))
                    throw new AssertionError(i);
            }
        }
        List<String> parts = live.split(body);
        if (!parts.get(0).equals(table) || !parts.get(1).equals(code)) throw new AssertionError();
        String partial = "z".repeat(1101)+"|a\nb";
        List<String> before = live.split(partial);
        if (before.size()!=2 || live.split(partial+"|c").size()!=1 || before.size()!=2)
            throw new AssertionError("unfinished table");
        List<String> first = live.split(body);
        if (live.split(body+"more").get(0)!=first.get(0)) throw new AssertionError("rebuilt prefix");
        System.out.println("Live/committed Markdown, interrupted stream, table extension and prefix reuse passed");
    }
}
