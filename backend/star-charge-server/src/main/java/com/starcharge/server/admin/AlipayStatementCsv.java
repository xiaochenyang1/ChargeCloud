package com.starcharge.server.admin;

import org.apache.commons.csv.*;
import org.springframework.http.HttpStatus;
import org.springframework.web.multipart.MultipartFile;

import java.io.*;
import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.nio.charset.*;
import java.time.*;
import java.time.format.*;
import java.util.*;

/** Reads the detail CSV inside an Alipay trade statement archive. */
final class AlipayStatementCsv {
    static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private static final DateTimeFormatter TIME =
            DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss")
                    .withResolverStyle(ResolverStyle.STRICT);
    final String kind, number, payment, trade, state;
    final BigDecimal amount;
    final long completed;

    private AlipayStatementCsv(CSVRecord row, Map<String, Integer> columns, LocalDate day) {
        String type = value(row, columns, "业务类型");
        boolean refund = "退款".equals(type);
        if (!refund && !"交易".equals(type) && !"支付".equals(type)) throw invalid("不支持的业务类型");
        kind = refund ? "REFUND" : "PAYMENT";
        payment = identifier(value(row, columns, "商户订单号"));
        trade = identifier(value(row, columns, "支付宝交易号"));
        number = refund ? identifier(value(row, columns, "退款批次号/请求号")) : payment;
        String money = value(row, columns, "订单金额(元)");
        if (!money.matches("-?[0-9]{1,22}(\\.[0-9]{1,2})?")) throw invalid("金额必须精确到分");
        BigDecimal signed = new BigDecimal(money);
        if (!refund && signed.signum() < 0) throw invalid("付款金额不能为负");
        amount = signed.abs().setScale(2);
        String status =
                columns.containsKey("交易状态")
                        ? value(row, columns, "交易状态")
                        : (refund ? "退款成功" : "交易成功");
        if (status.isEmpty() || status.length() > 32) throw invalid("交易状态无效");
        state = status;
        try {
            LocalDateTime date = LocalDateTime.parse(value(row, columns, "完成时间"), TIME);
            if (!date.toLocalDate().equals(day)) throw invalid("完成时间与所选交易日不一致");
            completed = date.atZone(ZONE).toInstant().toEpochMilli();
        } catch (DateTimeParseException e) {
            throw invalid("完成时间格式应为 yyyy-MM-dd HH:mm:ss");
        }
    }

    static byte[] bytes(MultipartFile file) {
        if (file.isEmpty() || file.getSize() > 1024 * 1024) throw invalid("请选择 1 MiB 以内的交易明细 CSV");
        try {
            return file.getBytes();
        } catch (IOException e) {
            throw invalid("无法读取文件");
        }
    }

    static List<AlipayStatementCsv> parse(byte[] bytes, LocalDate day) {
        String text;
        try {
            text = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
        } catch (CharacterCodingException e) {
            try {
                text =
                        Charset.forName("GB18030")
                                .newDecoder()
                                .decode(ByteBuffer.wrap(bytes))
                                .toString();
            } catch (CharacterCodingException bad) {
                throw invalid("请使用 UTF-8 或 GB18030 编码的 CSV");
            }
        }
        if (text.startsWith("\ufeff")) text = text.substring(1);
        Map<String, Integer> columns = new HashMap<>();
        List<AlipayStatementCsv> rows = new ArrayList<>();
        Set<String> numbers = new HashSet<>();
        try (CSVParser csv =
                CSVParser.parse(text, CSVFormat.DEFAULT.withTrim().withCommentMarker('#'))) {
            for (CSVRecord row : csv) {
                if (columns.isEmpty()) {
                    for (int i = 0; i < row.size(); i++) {
                        String name = row.get(i).trim().replace('（', '(').replace('）', ')');
                        if (!name.isEmpty() && columns.put(name, i) != null) throw invalid("列名重复");
                    }
                    for (String name :
                            Arrays.asList(
                                    "业务类型", "完成时间", "支付宝交易号", "商户订单号", "订单金额(元)", "退款批次号/请求号"))
                        if (!columns.containsKey(name)) throw invalid("交易明细缺少列「" + name + "」");
                    continue;
                }
                if (rows.size() >= 5000) throw invalid("单日文件最多支持 5000 条明细");
                AlipayStatementCsv entry = new AlipayStatementCsv(row, columns, day);
                if (!numbers.add(entry.kind + ":" + entry.number)) throw invalid("同一文件出现重复单号");
                rows.add(entry);
            }
        } catch (IOException | IllegalStateException e) {
            throw invalid("CSV 引号或分隔符格式有误");
        }
        if (columns.isEmpty()) throw invalid("缺少交易明细表头");
        return rows;
    }

    private static String value(CSVRecord row, Map<String, Integer> columns, String name) {
        int i = columns.get(name);
        if (i >= row.size()) throw invalid("明细行缺少「" + name + "」");
        return row.get(i).trim();
    }

    private static String identifier(String raw) {
        if (!raw.matches("[a-zA-Z0-9_-]{1,64}")) throw invalid("支付、交易或退款请求号无效");
        return raw;
    }

    static AdminProblem invalid(String message) {
        return new AdminProblem(HttpStatus.BAD_REQUEST, "INVALID_STATEMENT", message);
    }
}
