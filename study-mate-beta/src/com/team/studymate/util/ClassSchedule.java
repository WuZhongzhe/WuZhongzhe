package com.team.studymate.util;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 学校 12 节课时间表。用户说「第一二节」「第 3-4 节」时，除非句子里已经给出
 * 明确的 HH:mm 时间段，一律按这张表换算：取首节的开始时间、末节的结束时间。
 */
public final class ClassSchedule {

    private static final String[][] PERIODS = {
            {"08:30", "09:15"}, {"09:20", "10:05"},
            {"10:25", "11:10"}, {"11:15", "12:00"},
            {"13:50", "14:35"}, {"14:40", "15:25"},
            {"15:30", "16:15"}, {"16:30", "17:15"},
            {"17:20", "18:05"}, {"18:30", "19:15"},
            {"19:20", "20:05"}, {"20:10", "20:55"}
    };

    private static final Pattern PERIOD = Pattern.compile(
            "(?:第)?\\s*([0-9０-９一二三四五六七八九十]+"
                    + "(?:\\s*[、,，~～\\-—到至和及]\\s*[0-9０-９一二三四五六七八九十]+)*)\\s*节");

    private static final Pattern DIGITS = Pattern.compile("[0-9０-９]+");
    private static final Pattern RANGE = Pattern.compile("[~～\\-—到至]");
    private static final Pattern CLOCK = Pattern.compile("\\d{1,2}:\\d{2}");
    private static final String CN = "一二三四五六七八九";

    private ClassSchedule() {
    }

    /** 把节次表述换算成时间段；没有节次表述或序号越界时返回 null。 */
    public static Span parse(String text) {
        if (text == null || text.isEmpty()) {
            return null;
        }
        Matcher matcher = PERIOD.matcher(text);
        if (!matcher.find()) {
            return null;
        }
        String raw = matcher.group(1);
        List<Integer> numbers = numbers(raw);
        if (numbers.isEmpty()) {
            return null;
        }
        for (int value : numbers) {
            if (value < 1 || value > PERIODS.length) {
                return null;
            }
        }
        int first = Collections.min(numbers);
        int last = Collections.max(numbers);
        return new Span(PERIODS[first - 1][0], PERIODS[last - 1][1], first, last);
    }

    /** 句子里是否出现节次表述。 */
    public static boolean mentions(String text) {
        return text != null && PERIOD.matcher(text).find() && parse(text) != null;
    }

    /** 是否给出了明确时间段。「上午」「下午」只是模糊时段，不算特别说明。 */
    public static boolean hasExplicitTime(String text) {
        return text != null && CLOCK.matcher(text).find();
    }

    /**
     * 工具层兜底：即使模型把「第一二节」原样塞进 startTime，也换算成起止时间。
     * 句子里已有明确 HH:mm 时不改动，尊重用户的特别说明。
     */
    public static Map<String, Object> normalize(Map<String, Object> arguments) {
        Map<String, Object> copy = new LinkedHashMap<>(arguments);
        String start = Json.text(copy, "startTime", "");
        String end = Json.text(copy, "endTime", "");
        Span span = parse(start);
        if (span == null) {
            span = parse(end);
        }
        if (span != null && !hasExplicitTime(start)) {
            copy.put("startTime", span.start());
            copy.put("endTime", span.end());
        }
        return copy;
    }

    /** 供工具描述与系统提示词复用的时间表文本。 */
    public static String table() {
        StringBuilder builder = new StringBuilder();
        for (int i = 0; i < PERIODS.length; i++) {
            if (i > 0) {
                builder.append("，");
            }
            builder.append("第").append(i + 1).append("节 ")
                    .append(PERIODS[i][0]).append("-").append(PERIODS[i][1]);
        }
        return builder.toString();
    }

    private static List<Integer> numbers(String raw) {
        List<Integer> result = new ArrayList<>();
        boolean arabic = DIGITS.matcher(raw).find();
        if (arabic) {
            Matcher matcher = DIGITS.matcher(raw);
            while (matcher.find()) {
                result.add(Integer.parseInt(toHalfWidth(matcher.group())));
            }
        } else {
            result.addAll(chineseNumbers(raw));
        }
        // 「3-5 节」「3 到 5 节」展开成 3、4、5；「第一二节」本身已是逐节列举
        if (RANGE.matcher(raw).find() && result.size() == 2
                && result.get(0) < result.get(1)) {
            List<Integer> expanded = new ArrayList<>();
            for (int i = result.get(0); i <= result.get(1); i++) {
                expanded.add(i);
            }
            return expanded;
        }
        return result;
    }

    private static List<Integer> chineseNumbers(String raw) {
        List<Integer> result = new ArrayList<>();
        int i = 0;
        while (i < raw.length()) {
            char c = raw.charAt(i);
            if (c == '十') {
                if (i + 1 < raw.length() && CN.indexOf(raw.charAt(i + 1)) >= 0) {
                    result.add(10 + CN.indexOf(raw.charAt(i + 1)) + 1);
                    i += 2;
                } else {
                    result.add(10);
                    i++;
                }
                continue;
            }
            int value = CN.indexOf(c);
            if (value >= 0) {
                // 「十一二」里的第二个数字接续成 12，而不是单独的 2
                int previous = result.isEmpty() ? 0 : result.get(result.size() - 1);
                if (previous >= 10 && previous < 20 && value < 2) {
                    result.add(10 + value + 1);
                } else {
                    result.add(value + 1);
                }
            }
            i++;
        }
        return result;
    }

    private static String toHalfWidth(String value) {
        StringBuilder builder = new StringBuilder();
        for (char c : value.toCharArray()) {
            builder.append(c >= '０' && c <= '９' ? (char) (c - '０' + '0') : c);
        }
        return builder.toString();
    }

    /** 换算结果：起止时间与首尾节次。 */
    public static final class Span {

        private final String start;
        private final String end;
        private final int first;
        private final int last;

        private Span(String start, String end, int first, int last) {
            this.start = start;
            this.end = end;
            this.first = first;
            this.last = last;
        }

        public String start() {
            return start;
        }

        public String end() {
            return end;
        }

        public int first() {
            return first;
        }

        public int last() {
            return last;
        }
    }
}
