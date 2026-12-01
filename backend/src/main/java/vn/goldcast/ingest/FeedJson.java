package vn.goldcast.ingest;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.text.Normalizer;
import java.util.Locale;

/** Tien ich dung chung cho cac parser JSON cua nguon gia. */
final class FeedJson {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private FeedJson() {}

    /** Doc JSON; {@code null} khi rong hoac khong phai JSON (vi du trang loi HTML). */
    static JsonNode read(String body) {
        if (body == null || body.isBlank()) {
            return null;
        }
        try {
            return MAPPER.readTree(body);
        } catch (Exception ex) {
            return null;
        }
    }

    /** So duong tu chuoi hoac so; {@code null} khi khong doc duoc. */
    static BigDecimal positive(JsonNode node) {
        if (node == null || node.isNull()) {
            return null;
        }
        try {
            BigDecimal value = node.isNumber() ? node.decimalValue() : new BigDecimal(node.asText().trim());
            return value.signum() > 0 ? value : null;
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    static boolean within(BigDecimal value, long min, long max) {
        return value != null && value.compareTo(BigDecimal.valueOf(min)) >= 0
                && value.compareTo(BigDecimal.valueOf(max)) <= 0;
    }

    /** Chu thuong, bo dau tieng Viet, de so ten dia diem khong phu thuoc cach viet. */
    static String fold(String value) {
        if (value == null) {
            return "";
        }
        String normalised = Normalizer.normalize(value, Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "")
                .replace('đ', 'd')
                .replace('Đ', 'D');
        return normalised.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
    }
}
