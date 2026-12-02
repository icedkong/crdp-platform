package com.crdp.followup.research.app;

import com.crdp.followup.importer.domain.ImportCell;
import com.crdp.followup.importer.domain.ImportCellValidator;
import com.crdp.followup.importer.domain.ImportFieldRule;
import com.crdp.followup.research.infra.mapper.ResearchImportMapper.Row;
import com.crdp.form.field.domain.FieldType;
import com.crdp.form.record.app.FormService;
import com.crdp.form.record.app.FormService.FieldView;
import com.crdp.framework.excel.ExcelGateway;
import com.crdp.framework.excel.ExcelWorkbook;
import com.crdp.framework.excel.SimpleXlsx;
import com.crdp.framework.web.ApiException;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.InputStream;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

@Component
public class ResearchImportWorkbook {
    private static final List<String> KEYS =
            List.of("patientId", "enrollmentId", "nodeId", "visitDate");
    private static final int MAX_ROWS = 5000;
    private static final int MAX_COLUMNS = 1024;
    private final ExcelGateway excel;
    private final ResearchRecordService records;
    private final FormService forms;
    private final ObjectMapper json;

    public ResearchImportWorkbook(
            ExcelGateway excel,
            ResearchRecordService records,
            FormService forms,
            ObjectMapper json) {
        this.excel = excel;
        this.records = records;
        this.forms = forms;
        this.json = json;
    }

    byte[] template(long project, long patient, long enrollment, long node, LocalDate date) {
        var schema = records.importSchema(project, patient, enrollment, node, date);
        var headers = new ArrayList<>(KEYS);
        headers.addAll(fields(schema).keySet());
        return SimpleXlsx.write(headers, List.of());
    }

    void read(long project, InputStream file, Consumer<Row> sink) {
        try (var workbook = open(file)) {
            if (workbook.sheetNames().size() != 1) throw invalid("工作簿须包含一张研究随访表");
            var sheet = workbook.sheet(workbook.sheetNames().getFirst());
            List<String> rawHeader = sheet.header();
            if (rawHeader == null) throw invalid("工作簿缺少研究导入表头");
            List<String> header = rawHeader.stream().map(String::strip).toList();
            if (header.size() < KEYS.size()
                    || header.size() > MAX_COLUMNS
                    || !header.subList(0, KEYS.size()).equals(KEYS)
                    || new HashSet<>(header).size() != header.size()
                    || header.stream().anyMatch(String::isBlank)) throw invalid("请使用研究导入模板并保留原列编码");
            int[] count = {0};
            sheet.dataRows(
                    (number, cells) -> {
                        if (cells.stream().allMatch(String::isBlank)) return;
                        if (++count[0] > MAX_ROWS) throw invalid("研究导入最多 5000 行");
                        sink.accept(prepare(project, number, header, cells));
                    });
            if (count[0] == 0) throw invalid("工作簿没有可导入行");
        } catch (IOException ex) {
            throw invalid("无法读取 XLSX 工作簿");
        }
    }

    private ExcelWorkbook open(InputStream input) throws IOException {
        try {
            return excel.open(input);
        } catch (IllegalStateException ex) {
            throw invalid("无法读取 XLSX 工作簿");
        }
    }

    private Row prepare(long project, int row, List<String> header, List<String> cells) {
        try {
            long patient = id(at(cells, 0));
            long enrollment = id(at(cells, 1));
            long node = id(at(cells, 2));
            LocalDate date = LocalDate.parse(at(cells, 3).strip());
            if (date.getYear() < 1000) return issue(row, "INVALID_ID_OR_DATE");
            var schema = records.importSchema(project, patient, enrollment, node, date);
            var fields = fields(schema);
            Map<String, Object> values = new LinkedHashMap<>();
            for (int i = KEYS.size(); i < cells.size(); i++) {
                var cell = new ImportCell(at(cells, i), row, i);
                if (cell.isBlank()) continue;
                FieldView field = i < header.size() ? fields.get(header.get(i)) : null;
                if (field == null) return issue(row, "FIELD_NOT_IN_TEMPLATE");
                values.put(field.key(), converted(field, cell));
            }
            Set<String> allowed =
                    fields.values().stream().map(FieldView::key).collect(Collectors.toSet());
            Map<String, Object> normalized =
                    new LinkedHashMap<>(
                            forms.writeGateData(schema.code(), schema.version(), values));
            normalized.keySet().retainAll(allowed);
            forms.validateResearchFields(
                    schema.code(), schema.version(), normalized, allowed, null);
            return new Row(
                    row,
                    patient,
                    enrollment,
                    node,
                    date,
                    json.writeValueAsString(normalized),
                    null,
                    null);
        } catch (NumberFormatException | DateTimeParseException ex) {
            return issue(row, "INVALID_ID_OR_DATE");
        } catch (ApiException ex) {
            return switch (ex.code()) {
                case 40400, 40901 -> issue(row, "TARGET_UNAVAILABLE");
                case 40001, 42200 -> issue(row, "FIELD_VALIDATION");
                default -> throw ex;
            };
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("研究导入暂存序列化失败", ex);
        }
    }

    private static Map<String, FieldView> fields(FormService.SchemaView schema) {
        return schema.categories().stream()
                .flatMap(c -> c.fields().stream())
                .collect(
                        Collectors.toMap(
                                FieldView::code,
                                Function.identity(),
                                (a, b) -> a,
                                LinkedHashMap::new));
    }

    private static Object converted(FieldView field, ImportCell cell) {
        var type = FieldType.ofCode(field.type()).orElseThrow(() -> invalid("字段类型无效"));
        var options =
                field.optionSet() == null
                        ? List.<FormService.OptionItemView>of()
                        : field.optionSet();
        if (options.stream().anyMatch(o -> o.code() instanceof String)) {
            if (type == FieldType.MULTI_SELECT) {
                return java.util.Arrays.stream(cell.normalized().split("[、，,；;]"))
                        .map(String::strip)
                        .map(value -> option(options, value))
                        .toList();
            }
            return option(options, cell.normalized());
        }
        var codes = new LinkedHashMap<Integer, String>();
        for (var option : options)
            if (option.code() instanceof Number number)
                codes.put(number.intValue(), option.label());
        var rule =
                new ImportFieldRule(
                        field.key(),
                        field.label(),
                        field.code(),
                        null,
                        field.storage(),
                        true,
                        type,
                        field.unit(),
                        field.decimals(),
                        field.hardRange() == null ? null : field.hardRange().min(),
                        field.hardRange() == null ? null : field.hardRange().max(),
                        null,
                        null,
                        false,
                        false,
                        codes,
                        null);
        var result = ImportCellValidator.check(rule, cell);
        if (!result.findings().isEmpty()) throw invalid("单元格类型、选项或范围无效");
        return result.value();
    }

    private static Object option(List<FormService.OptionItemView> options, String value) {
        return options.stream()
                .filter(o -> value.equals(o.code()) || value.equals(o.label()))
                .findFirst()
                .orElseThrow(() -> invalid("未找到选项"))
                .code();
    }

    private static String at(List<String> cells, int index) {
        return index < cells.size() ? cells.get(index) : "";
    }

    private static long id(String raw) {
        long value = Long.parseLong(raw.strip());
        if (value < 1) throw new NumberFormatException();
        return value;
    }

    private static Row issue(int row, String code) {
        return new Row(row, null, null, null, null, null, code, null);
    }

    private static ApiException invalid(String message) {
        return new ApiException(400, 40001, message);
    }
}
