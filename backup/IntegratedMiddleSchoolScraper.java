package inv;

import com.opencsv.CSVWriter;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.select.Elements;

import java.io.FileWriter;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import java.io.OutputStreamWriter;
import java.io.FileOutputStream;
import java.nio.charset.Charset;

public class IntegratedMiddleSchoolScraper {

    private static final String COMMON_YEAR = "2025";

    private static final String GRADE_BASE_URL =
            "https://apt2.me/apt/middleGrade.jsp";

    private static final String SPECIAL_BASE_URL =
            "https://apt2.me/apt/middle.jsp";

    private static final String GRADE = "3";
    private static final String TERM = "2";

    private static final List<String> SUBJECTS =
            List.of("국어", "영어", "수학");

    private static final List<String> AREA_CODES = List.of(
            "11", "26", "27", "28", "29", "30", "31", "36",
            "41", "42", "43", "44", "45", "46", "47", "48", "50"
    );

    public static void main(String[] args) throws Exception {
        Map<String, SchoolRow> schoolMap = collectGradeData();

        collectSpecialHighData(schoolMap);

        writeCsv(schoolMap);

        System.out.println("DONE");
    }

    private static Map<String, SchoolRow> collectGradeData() throws Exception {
        Map<String, SchoolRow> resultMap = new LinkedHashMap<>();

        for (String subject : SUBJECTS) {
            int page = 1;

            while (true) {
                String url = buildGradeUrl(page, subject);

                System.out.println("GRADE CALL : " + url);

                Document doc = fetchDocument(url);

                if (doc == null) {
                    System.out.println("GRADE SKIP OR STOP : " + url);
                    break;
                }

                List<SchoolRow> list = parseGradePage(doc, subject);

                if (list.isEmpty()) {
                    System.out.println("GRADE NO DATA. subject=" + subject + ", page=" + page);
                    break;
                }

                for (SchoolRow item : list) {
                    splitAddress(item);

                    String key = buildKey(item.addr1, item.addr2, item.schoolName);

                    SchoolRow saved = resultMap.getOrDefault(key, new SchoolRow());

                    copyBaseInfo(saved, item);

                    if ("국어".equals(subject)) {
                        saved.korean = item.korean;
                    } else if ("영어".equals(subject)) {
                        saved.english = item.english;
                    } else if ("수학".equals(subject)) {
                        saved.math = item.math;
                    }

                    resultMap.put(key, saved);
                }

                page++;

                Thread.sleep(1000);
            }
        }

        for (SchoolRow row : resultMap.values()) {
            row.average = calcAverage(row);
        }

        return resultMap;
    }

    private static void collectSpecialHighData(Map<String, SchoolRow> schoolMap) throws Exception {
        for (String area : AREA_CODES) {
            int page = 1;

            while (true) {
                String url = SPECIAL_BASE_URL
                        + "?area=" + area
                        + "&pages=" + page
                        + "&Cmb_year=" + COMMON_YEAR;

                System.out.println("SPECIAL CALL : " + url);

                Document doc = fetchDocument(url);

                if (doc == null) {
                    System.out.println("SPECIAL SKIP OR STOP : " + url);
                    break;
                }

                List<SchoolRow> list = parseSpecialPage(doc);

                if (list.isEmpty()) {
                    System.out.println("SPECIAL NO DATA. area=" + area + ", page=" + page);
                    break;
                }

                for (SchoolRow item : list) {
                    splitAddress(item);

                    String key = buildKey(item.addr1, item.addr2, item.schoolName);

                    SchoolRow saved = schoolMap.getOrDefault(key, new SchoolRow());

                    copyBaseInfo(saved, item);

                    saved.specialHighCount = item.specialHighCount;

                    schoolMap.put(key, saved);
                }

                page++;

                Thread.sleep(1000);
            }
        }
    }

    private static Document fetchDocument(String url) {
        int maxRetry = 5;

        for (int i = 1; i <= maxRetry; i++) {
            try {
                byte[] body = Jsoup.connect(url)
                        .userAgent("Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/120 Safari/537.36")
                        .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                        .header("Accept-Language", "ko-KR,ko;q=0.9,en-US;q=0.8,en;q=0.7")
                        .referrer("https://apt2.me/")
                        .timeout(30000)
                        .ignoreHttpErrors(true)
                        .execute()
                        .bodyAsBytes();

                // apt2.me 응답 한글은 MS949/EUC-KR 계열로 읽는 게 안전함
                String html = new String(body, Charset.forName("MS949"));

                if (i > 1) {
                    System.out.println("FETCH SUCCESS after retry=" + i + " : " + url);
                }

                return Jsoup.parse(html, url);

            } catch (Exception e) {
                System.out.println("FETCH FAIL retry=" + i + "/" + maxRetry);
                System.out.println("URL : " + url);
                System.out.println("ERROR : " + e.getClass().getSimpleName() + " - " + e.getMessage());

                try {
                    Thread.sleep(5000L * i);
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                    return null;
                }
            }
        }

        System.out.println("FETCH GIVE UP : " + url);
        return null;
    }

    private static String buildGradeUrl(int page, String subject) {
        return GRADE_BASE_URL
                + "?pages=" + page
                + "&area=00"
                + "&Cmb_year=" + encode(COMMON_YEAR)
                + "&Cmb_grade=" + encode(GRADE)
                + "&Cmb_term=" + encode(TERM)
                + "&Cmb_subject=" + encode(subject);
    }

    private static List<SchoolRow> parseGradePage(Document doc, String subject) {
        List<SchoolRow> result = new ArrayList<>();

        Elements rows = doc.select("tr");

        for (Element row : rows) {
            Elements tds = row.select("td.td_style1");

            if (tds.size() < 2) {
                continue;
            }

            Element schoolTd = tds.get(0);
            Element scoreTd = tds.get(1);

            Element schoolNameEl = schoolTd.selectFirst("span");
            Element linkEl = schoolTd.selectFirst("a");

            if (schoolNameEl == null || linkEl == null) {
                continue;
            }

            String schoolName = clean(schoolNameEl.text());
            String linkText = clean(linkEl.text());
            String schoolType = linkText.replace(schoolName, "").trim();

            List<String> lines = schoolTd.html()
                    .replaceAll("(?i)<br[^>]*>", "\n")
                    .replace("&nbsp;", " ")
                    .lines()
                    .map(line -> Jsoup.parse(line).text())
                    .map(IntegratedMiddleSchoolScraper::clean)
                    .filter(s -> !s.isBlank())
                    .toList();

            String address = "";

            for (String line : lines) {
                if (line.contains("특목고실적")) {
                    continue;
                }

                if (line.equals(subject)) {
                    continue;
                }

                if (isAddressLine(line)) {
                    address = line;
                    break;
                }
            }

            String scoreText = clean(scoreTd.text());
            String score = "";

            String[] scoreParts = scoreText.split("\\s+");

            if (scoreParts.length > 0) {
                score = scoreParts[0];
            }

            if (schoolName.isBlank() || address.isBlank() || score.isBlank()) {
                continue;
            }

            SchoolRow item = new SchoolRow();
            item.address = address;
            item.schoolName = schoolName;
            item.schoolType = schoolType;

            if ("국어".equals(subject)) {
                item.korean = score;
            } else if ("영어".equals(subject)) {
                item.english = score;
            } else if ("수학".equals(subject)) {
                item.math = score;
            }

            result.add(item);
        }

        return result;
    }

    private static List<SchoolRow> parseSpecialPage(Document doc) {
        List<SchoolRow> result = new ArrayList<>();

        Elements rows = doc.select("tr");

        for (Element row : rows) {
            Elements tds = row.select("td.td_style1");

            if (tds.size() < 3) {
                continue;
            }

            Element schoolTd = tds.get(0);
            Element totalTd = tds.get(2);

            Element schoolNameEl = schoolTd.selectFirst("span");

            if (schoolNameEl == null) {
                continue;
            }

            String schoolName = clean(schoolNameEl.text());
            String address = extractAddress(schoolTd);
            String specialCount = extractSpecialCount(totalTd);

            if (schoolName.isBlank() || address.isBlank()) {
                continue;
            }

            SchoolRow item = new SchoolRow();
            item.address = address;
            item.schoolName = schoolName;
            item.specialHighCount = specialCount;

            result.add(item);
        }

        return result;
    }

    private static void splitAddress(SchoolRow row) {
        String address = normalizeSido(row.address);

        String[] parts = address.split("\\s+");

        List<String> valid = new ArrayList<>();

        for (String p : parts) {
            if (p.matches(".*\\d.*")) {
                continue;
            }

            valid.add(p);
        }

        row.addr1 = get(valid, 0);
        row.addr2 = get(valid, 1);
        row.addr3 = get(valid, 2);
        row.addr4 = get(valid, 3);
    }

    private static String normalizeSido(String s) {
        if (s == null) {
            return "";
        }

        return s
                .replace("서울특별시", "서울")
                .replace("부산광역시", "부산")
                .replace("대구광역시", "대구")
                .replace("인천광역시", "인천")
                .replace("광주광역시", "광주")
                .replace("대전광역시", "대전")
                .replace("울산광역시", "울산")
                .replace("세종특별자치시", "세종")
                .replace("강원특별자치도", "강원")
                .replace("전북특별자치도", "전북")
                .replace("제주특별자치도", "제주")
                .replace("경기도", "경기")
                .replace("강원도", "강원")
                .replace("충청북도", "충북")
                .replace("충청남도", "충남")
                .replace("전라북도", "전북")
                .replace("전라남도", "전남")
                .replace("경상북도", "경북")
                .replace("경상남도", "경남")
                .replace("제주도", "제주");
    }

    private static void writeCsv(Map<String, SchoolRow> map) throws Exception {
        String fileName = "merged_middle_school_" + COMMON_YEAR + ".csv";

        // Excel에서 바로 열 때 한글 안 깨지게 MS949로 저장
        try (CSVWriter writer =
                     new CSVWriter(
                             new OutputStreamWriter(
                                     new FileOutputStream(fileName),
                                     Charset.forName("MS949")
                             )
                     )) {

            writer.writeNext(new String[]{
                    "주소1",
                    "주소2",
                    "주소3",
                    "주소4",
                    "학교명",
                    "분류",
                    "국어",
                    "영어",
                    "수학",
                    "평균",
                    "특목고계"
            });

            for (SchoolRow row : map.values()) {
                writer.writeNext(new String[]{
                        row.addr1,
                        row.addr2,
                        row.addr3,
                        row.addr4,
                        row.schoolName,
                        row.schoolType,
                        row.korean,
                        row.english,
                        row.math,
                        row.average,
                        row.specialHighCount
                });
            }
        }

        System.out.println("CSV CREATED : " + fileName);
    }

    private static void copyBaseInfo(SchoolRow target, SchoolRow src) {
        if (isBlank(target.address)) {
            target.address = src.address;
        }

        if (isBlank(target.schoolName)) {
            target.schoolName = src.schoolName;
        }

        if (isBlank(target.schoolType)) {
            target.schoolType = src.schoolType;
        }

        if (isBlank(target.addr1)) {
            target.addr1 = src.addr1;
        }

        if (isBlank(target.addr2)) {
            target.addr2 = src.addr2;
        }

        if (isBlank(target.addr3)) {
            target.addr3 = src.addr3;
        }

        if (isBlank(target.addr4)) {
            target.addr4 = src.addr4;
        }
    }

    private static String buildKey(String addr1, String addr2, String schoolName) {
        return clean(addr1)
                + "|"
                + clean(addr2)
                + "|"
                + clean(schoolName);
    }

    private static String extractAddress(Element schoolTd) {
        List<String> lines = schoolTd.html()
                .replaceAll("(?i)<br[^>]*>", "\n")
                .replace("&nbsp;", " ")
                .lines()
                .map(line -> Jsoup.parse(line).text())
                .map(IntegratedMiddleSchoolScraper::clean)
                .filter(s -> !s.isBlank())
                .toList();

        for (String line : lines) {
            if (line.contains("년도별실적")) {
                continue;
            }

            if (line.contains("성취도")) {
                continue;
            }

            if (isAddressLine(line)) {
                return line;
            }
        }

        return "";
    }

    private static String extractSpecialCount(Element totalTd) {
        List<String> lines = totalTd.html()
                .replaceAll("(?i)<br[^>]*>", "\n")
                .replace("&nbsp;", " ")
                .lines()
                .map(line -> Jsoup.parse(line).text())
                .map(IntegratedMiddleSchoolScraper::clean)
                .filter(s -> !s.isBlank())
                .toList();

        for (String line : lines) {
            if (line.matches("^\\d+\\s*명$")) {
                return line.replace("명", "").trim();
            }
        }

        String text = clean(totalTd.text());

        Matcher matcher =
                Pattern.compile("(\\d+)\\s*명")
                        .matcher(text);

        if (matcher.find()) {
            return matcher.group(1);
        }

        return "";
    }

    private static boolean isAddressLine(String line) {
        if (line == null || line.isBlank()) {
            return false;
        }

        return line.contains("서울")
                || line.contains("부산")
                || line.contains("대구")
                || line.contains("인천")
                || line.contains("광주")
                || line.contains("대전")
                || line.contains("울산")
                || line.contains("세종")
                || line.contains("경기")
                || line.contains("강원")
                || line.contains("충북")
                || line.contains("충남")
                || line.contains("전북")
                || line.contains("전남")
                || line.contains("경북")
                || line.contains("경남")
                || line.contains("제주")
                || line.contains("특별시")
                || line.contains("광역시")
                || line.contains("특별자치시")
                || line.contains("특별자치도")
                || line.contains("도 ");
    }

    private static String calcAverage(SchoolRow row) {
        List<Double> scores = new ArrayList<>();

        addScore(scores, row.korean);
        addScore(scores, row.english);
        addScore(scores, row.math);

        if (scores.isEmpty()) {
            return "";
        }

        double avg = scores.stream()
                .mapToDouble(Double::doubleValue)
                .average()
                .orElse(0);

        return String.format("%.1f", avg);
    }

    private static void addScore(List<Double> scores, String value) {
        try {
            if (!isBlank(value)) {
                scores.add(Double.parseDouble(value));
            }
        } catch (Exception ignored) {
        }
    }

    private static String encode(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8);
    }

    private static String clean(String s) {
        if (s == null) {
            return "";
        }

        return s.replace("\u00A0", " ")
                .replace("　", " ")
                .replaceAll("\\s+", " ")
                .trim();
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }

    private static String get(List<String> list, int idx) {
        if (idx >= list.size()) {
            return "";
        }

        return list.get(idx);
    }

    static class SchoolRow {
        String address = "";

        String addr1 = "";
        String addr2 = "";
        String addr3 = "";
        String addr4 = "";

        String schoolName = "";

        String schoolType = "";

        String korean = "";
        String english = "";
        String math = "";

        String average = "";

        String specialHighCount = "";
    }
}