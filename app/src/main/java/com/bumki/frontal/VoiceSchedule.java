package com.bumki.frontal;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 말로 일정 넣기: 한국어 문장 → 제목·날짜·시간·장소.
 * 앱 안(웹 화면)의 parseSchedule 과 같은 규칙을 그대로 옮겼어요. 잠금화면 바로가기에서 씀.
 */
public final class VoiceSchedule {
    public String raw = "", title = "새 일정", date = "", start = "", end = "", location = "";
    public boolean allDay = true;

    private static final Map<String, Integer> NUM = new HashMap<>();
    static {
        String[] k = {"열한", "열두", "열", "한", "두", "세", "네", "다섯", "여섯", "일곱", "여덟", "아홉"};
        int[] v = {11, 12, 10, 1, 2, 3, 4, 5, 6, 7, 8, 9};
        for (int i = 0; i < k.length; i++) NUM.put(k[i], v[i]);
    }
    private static final String DOW = "일월화수목금토";
    private static final String H = "(\\d{1,2}|열한|열두|열|한|두|세|네|다섯|여섯|일곱|여덟|아홉)";
    private static final String P = "(오전|오후|아침|낮|저녁|밤|새벽)?";

    private String s;

    private static Integer num(String x) {
        if (x == null) return null;
        if (x.matches("\\d+")) return Integer.parseInt(x);
        return NUM.get(x);
    }

    private static Integer hour(String period, Integer h) {
        if (h == null) return null;
        String p = period == null ? "" : period;
        if (p.matches(".*(오후|저녁|밤).*")) return h < 12 ? h + 12 : h;
        if (p.matches(".*(오전|아침|새벽).*")) return h == 12 ? 0 : h;
        if (p.contains("낮")) return h < 7 ? h + 12 : h;
        return (h >= 1 && h <= 6) ? h + 12 : h;
    }

    private interface Fn { boolean apply(Matcher m); }

    private boolean eat(String re, Fn fn) {
        Matcher m = Pattern.compile(re).matcher(s);
        if (!m.find()) return false;
        if (!fn.apply(m)) return false;
        s = s.substring(0, m.start()) + " " + s.substring(m.end());
        return true;
    }

    private static int[] tm(String p, String h, boolean half, String mm) {
        Integer hh = hour(p, num(h));
        if (hh == null || hh > 23) return null;
        return new int[]{hh, half ? 30 : (mm != null ? Integer.parseInt(mm) : 0)};
    }

    private static LocalDate monthDay(LocalDate base, int mo, int d) {
        try {
            LocalDate x = LocalDate.of(base.getYear(), mo, d);
            if (x.isBefore(base)) x = LocalDate.of(base.getYear() + 1, mo, d);
            return x;
        } catch (Exception e) { return null; }
    }

    private static String pad(int n) { return n < 10 ? "0" + n : String.valueOf(n); }

    public static VoiceSchedule parse(String rawText, LocalDateTime now) {
        VoiceSchedule r = new VoiceSchedule();
        r.raw = rawText == null ? "" : rawText.trim();
        r.s = " " + r.raw.replaceAll("[.,!?]", " ").replaceAll("\\s+", " ").trim() + " ";
        final LocalDate base = now.toLocalDate();
        final LocalDate[] date = {null};
        final int[][] start = {null}, end = {null};
        final int[] dur = {-1};
        final String[] loc = {""};
        final int dowBase = base.getDayOfWeek().getValue() % 7; // 일=0

        // 날짜
        boolean got = r.eat("(\\d{1,2})\\s*월\\s*(\\d{1,2})\\s*일(에|에는|날)?", m -> { date[0] = monthDay(base, Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2))); return date[0] != null; })
            || r.eat("(\\d{1,2})\\s*/\\s*(\\d{1,2})(에|에는)?", m -> { date[0] = monthDay(base, Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2))); return date[0] != null; })
            || r.eat("다음\\s*달\\s*(\\d{1,2})\\s*일(에|에는)?", m -> { try { date[0] = base.plusMonths(1).withDayOfMonth(Integer.parseInt(m.group(1))); return true; } catch (Exception e) { return false; } })
            || r.eat("(\\d{1,2})\\s*일\\s*(뒤|후)(에)?", m -> { date[0] = base.plusDays(Integer.parseInt(m.group(1))); return true; })
            || r.eat("(다다음|다음|이번|담)\\s*주\\s*([월화수목금토일])요일(에|에는|날)?", m -> {
                int off = m.group(1).equals("다다음") ? 2 : (m.group(1).equals("이번") ? 0 : 1);
                LocalDate mon = base.minusDays((dowBase + 6) % 7);
                date[0] = mon.plusDays(off * 7L + ((DOW.indexOf(m.group(2)) + 6) % 7)); return true; })
            || r.eat("([월화수목금토일])요일(에|에는|날)?", m -> { int g = DOW.indexOf(m.group(1)); date[0] = base.plusDays((g - dowBase + 7) % 7); return true; })
            || r.eat("(오늘|금일)(은|에|에는)?", m -> { date[0] = base; return true; })
            || r.eat("(내일)(은|에|에는)?", m -> { date[0] = base.plusDays(1); return true; })
            || r.eat("(모레)(는|에|에는)?", m -> { date[0] = base.plusDays(2); return true; })
            || r.eat("(글피)(는|에|에는)?", m -> { date[0] = base.plusDays(3); return true; })
            || r.eat("\\s(\\d{1,2})\\s*일(에|에는|날)?\\s", m -> {
                try {
                    LocalDate d = base.withDayOfMonth(Integer.parseInt(m.group(1)));
                    if (d.isBefore(base)) d = base.plusMonths(1).withDayOfMonth(Integer.parseInt(m.group(1)));
                    date[0] = d; return true;
                } catch (Exception e) { return false; } });

        // 시간
        boolean t = r.eat(P + "\\s*" + H + "\\s*시\\s*(반|(\\d{1,2})\\s*분)?\\s*(부터|에서|~|-)\\s*" + P + "\\s*" + H + "\\s*시\\s*(반|(\\d{1,2})\\s*분)?\\s*(까지)?", m -> {
                start[0] = tm(m.group(1), m.group(2), "반".equals(m.group(3)), m.group(4));
                String p2 = m.group(6) != null ? m.group(6) : m.group(1);
                int[] e = tm(p2, m.group(7), "반".equals(m.group(8)), m.group(9));
                if (start[0] != null && e != null && (e[0] * 60 + e[1]) <= (start[0][0] * 60 + start[0][1]) && e[0] < 12) e = new int[]{e[0] + 12, e[1]};
                end[0] = e; return start[0] != null; })
            || r.eat(P + "\\s*" + H + "\\s*시(?!간)\\s*(반|(\\d{1,2})\\s*분)?(에|에는|부터|쯤|까지)?", m -> { start[0] = tm(m.group(1), m.group(2), "반".equals(m.group(3)), m.group(4)); return start[0] != null; })
            || r.eat(P + "\\s*(\\d{1,2}):(\\d{2})(에|부터)?", m -> { start[0] = new int[]{hour(m.group(1), Integer.parseInt(m.group(2))), Integer.parseInt(m.group(3))}; return true; })
            || r.eat("정오(에)?", m -> { start[0] = new int[]{12, 0}; return true; });
        if (start[0] == null) r.eat("(아침|점심|저녁|밤)(에|에는|쯤)?(?=\\s)", m -> {
            String w = m.group(1); int h = w.equals("아침") ? 8 : w.equals("점심") ? 12 : w.equals("저녁") ? 19 : 21;
            start[0] = new int[]{h, 0}; return true; });
        boolean d = r.eat("(\\d+|한|두|세|네)\\s*시간\\s*(반)?\\s*(동안)?", m -> { Integer n = num(m.group(1)); if (n == null) return false; dur[0] = n * 60 + (m.group(2) != null ? 30 : 0); return true; })
            || r.eat("(\\d+)\\s*분\\s*동안", m -> { dur[0] = Integer.parseInt(m.group(1)); return true; });

        // 장소
        r.eat("\\s([^\\s]+?)에서\\s", m -> { if (m.group(1).matches("^(거기|여기|저기)$")) return false; loc[0] = m.group(1); return true; });

        // 제목
        String title = r.s.replaceAll("(일정|약속)?\\s*(을|를)?\\s*(잡아\\s*줘|넣어\\s*줘|추가해\\s*줘|추가\\s*해줘|등록해\\s*줘|저장해\\s*줘|기록해\\s*줘|해\\s*줘|알려\\s*줘|잡아\\s*주세요|넣어\\s*주세요|추가해\\s*주세요)", " ")
            .replaceAll("\\s(에|에는|은|는|이|가|을|를|부터|까지|쯤|날)\\s", " ")
            .replaceAll("\\s+(있어|있어요|있음|있다|있습니다)\\s*$", " ")
            .replaceAll("\\s+", " ").trim()
            .replaceAll("^(에|에는|은|는|부터)\\s+", "").replaceAll("\\s+일정$", "").trim();
        r.title = title.isEmpty() ? "새 일정" : title;

        if (date[0] == null) {
            if (start[0] != null) {
                LocalDateTime at = base.atTime(start[0][0], start[0][1]);
                date[0] = at.isAfter(now) ? base : base.plusDays(1);
            } else date[0] = base;
        }
        if (start[0] != null && end[0] == null) {
            int em = start[0][0] * 60 + start[0][1] + (dur[0] > 0 ? dur[0] : 60);
            end[0] = new int[]{(em / 60) % 24, em % 60};
        }
        r.date = date[0].toString();
        r.allDay = start[0] == null;
        r.start = start[0] == null ? "" : pad(start[0][0]) + ":" + pad(start[0][1]);
        r.end = end[0] == null ? "" : pad(end[0][0]) + ":" + pad(end[0][1]);
        r.location = loc[0];
        return r;
    }

    public String label() {
        LocalDate d = LocalDate.parse(date);
        String dow = String.valueOf(DOW.charAt(d.getDayOfWeek() == DayOfWeek.SUNDAY ? 0 : d.getDayOfWeek().getValue()));
        return d.getMonthValue() + "/" + d.getDayOfMonth() + "(" + dow + ") " + (allDay ? "하루 종일" : start + "~" + end) + " " + title;
    }
}
