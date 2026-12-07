package com.crdp.form.field.app;

import com.crdp.form.field.domain.FieldDictStatus;
import com.crdp.form.field.domain.FieldType;
import com.crdp.form.field.infra.mapper.FieldRow;
import com.crdp.form.field.infra.mapper.FormFieldMapper;
import com.crdp.form.field.infra.mapper.FormRow;
import com.crdp.framework.audit.AuditEntry;
import com.crdp.framework.audit.AuditLogger;
import com.crdp.framework.security.CurrentSession;
import com.crdp.framework.security.SessionPrincipal;
import com.crdp.framework.web.ApiException;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * RS-28 / ADR 0010：界面新建字段（POST /api/hospital/form/fields，权限 followup:field:create；docs/api/form.md
 * §3、 pages.md §10.1）。
 *
 * <p>字段是配置不是代码：新建字段进本院字段字典，发布表单新版本后生效，不改表、不发版。稳定键与字段编码由系统生成 （表单内形如 {@code fNNN} 的最大序号加 1，字段编码 =
 * 稳定键，OQ-166），创建后不可改；存储方式固定 json。派生公式、 条件显示、条件必填随表单设计器（RS-29）提供，这里不收。
 *
 * <p>入口只对平台侧开放（ADR 0010）：医院会话须持敏感权限 followup:field:create（默认没有任何角色持有）；租户视角 代为配置的会话由 {@code
 * TenantViewGuardFilter} 按「可代为配置 ∧ 资源 field」放行后才到这里。敏感标记只有平台侧
 * 能设——它决定字段历史、检索、导入报告对这个字段的值怎么处理，不能由医院账号自行打开。
 */
@Service
public class FieldCreateService {

    /** 新建字段的权限码（敏感权限，平台库 V125 登记；Excel 导入的新增行同此权限）。 */
    public static final String CREATE_PERMISSION = "followup:field:create";

    /** 界面新建的选项集编码：{@code auto_} + 稳定键；撞上已有编码时追加序号。 */
    static final String OPTION_SET_PREFIX = "auto_";

    private static final int KEY_WIDTH = 3;

    /** 小数位上限（与页面输入框一致；double 的有效精度远大于此，这里只是防手滑）。 */
    private static final int DECIMALS_MAX = 6;

    private static final int LABEL_MAX = 128;
    private static final int HELP_MAX = 500;
    private static final int UNIT_MAX = 32;
    private static final Pattern NUMBERED_KEY = Pattern.compile("^f(\\d+)$");

    private final FormFieldMapper mapper;
    private final FieldDictionaryService dictionary;
    private final AuditLogger audit;
    private final ObjectMapper json = new ObjectMapper();

    public FieldCreateService(
            FormFieldMapper mapper, FieldDictionaryService dictionary, AuditLogger audit) {
        this.mapper = mapper;
        this.dictionary = dictionary;
        this.audit = audit;
    }

    /** 新建命令（弹窗里的输入）。稳定键与字段编码由系统生成，不在请求上。 */
    public record FieldCreateCommand(
            String formCode,
            String categoryKey,
            String label,
            String type,
            String unit,
            Integer decimals,
            Double hardMin,
            Double hardMax,
            Double softMin,
            Double softMax,
            Boolean required,
            Boolean sensitive,
            String help,
            Integer sortNo,
            String optionSetCode,
            List<OptionCreate> options) {}

    /** 新建选项：编码（整数）、显示名，带序数 / 互斥 / 需补充说明三个实施标记。 */
    public record OptionCreate(
            Integer code, String label, Integer ordinal, Boolean exclusive, Boolean needsDetail) {}

    /** 新建字段：校验 → 生成稳定键 → 落字段（新建选项集时连同选项）→ 审计与变更记录。字段在字典里立即可见，要发布表单 新版本后才进入表单。 */
    @Transactional
    public FieldDictionaryService.FieldView create(FieldCreateCommand command) {
        if (command == null) {
            throw bad("请求体不能为空");
        }
        FormRow form = dictionary.requireForm(command.formCode());
        if (!"ENABLED".equals(form.status())) {
            throw bad("表单已停用，不能新建字段");
        }
        SessionPrincipal session = CurrentSession.requireHospital();
        boolean platformSide = session.tenantView();
        long operator = session.userId();

        // 表单行锁：同一表单的并发新建在这里串行，生成的稳定键不重复
        if (mapper.lockForm(form.code()) == null) {
            throw new ApiException(404, 40400, "表单不存在");
        }
        List<FieldRow> existing = mapper.findFields(form.code(), null);
        if (existing.stream().noneMatch(row -> "json".equals(row.storageType()))) {
            throw bad("该表单的字段全部是系统绑定项（实体列 / 加密列），不能新建字段：" + form.name());
        }

        // 1. 身份与分类
        String label = requireLabel(command.label());
        Map<String, String> categoryLabels = dictionary.categoryLabels(form);
        String categoryKey = command.categoryKey() == null ? "" : command.categoryKey().trim();
        if (categoryKey.isEmpty()) {
            throw bad("分类必选");
        }
        if (!categoryLabels.containsKey(categoryKey)) {
            throw bad(
                    "分类不在表单分类中："
                            + categoryKey
                            + "（可用："
                            + String.join("、", categoryLabels.keySet())
                            + "）");
        }
        FieldType type = FieldType.ofCode(command.type()).orElse(null);
        if (type == null) {
            throw bad(
                    "类型只认 "
                            + Arrays.stream(FieldType.values())
                                    .filter(item -> item != FieldType.DERIVED)
                                    .map(FieldType::code)
                                    .reduce((a, b) -> a + "/" + b)
                                    .orElse("")
                            + "："
                            + command.type());
        }
        if (type == FieldType.DERIVED) {
            throw bad("派生字段不能在这里新建（公式随后续配置功能提供）");
        }

        // 2. 数值元数据：只有数值字段才有单位 / 小数位 / 范围
        String unit = optionalLength(command.unit(), UNIT_MAX, "单位");
        Integer decimals = command.decimals();
        if (decimals != null && (decimals < 0 || decimals > DECIMALS_MAX)) {
            throw bad("小数位须为 0–" + DECIMALS_MAX + " 的整数：" + decimals);
        }
        String hardRange = rangeOf(command.hardMin(), command.hardMax(), "拦截范围");
        String softRange = rangeOf(command.softMin(), command.softMax(), "提示范围");
        if (type != FieldType.NUMBER
                && (unit != null || decimals != null || hardRange != null || softRange != null)) {
            throw bad("只有数值字段才能设置单位、小数位与范围");
        }
        boolean required = Boolean.TRUE.equals(command.required());
        String help = optionalLength(command.help(), HELP_MAX, "帮助说明");
        if (Boolean.TRUE.equals(command.sensitive()) && !platformSide) {
            throw bad("敏感标记只能由平台侧设置（租户视角代为配置）");
        }
        boolean sensitive = Boolean.TRUE.equals(command.sensitive());

        // 3. 排序：缺省排到该分类末尾
        int sortNo =
                command.sortNo() != null
                        ? command.sortNo()
                        : existing.stream()
                                        .filter(row -> categoryKey.equals(row.categoryKey()))
                                        .mapToInt(FieldRow::sortNo)
                                        .max()
                                        .orElse(0)
                                + 10;

        // 4. 选项：选项型字段沿用已有选项集或新建一个；其他类型不能带
        String optionSetCode = blankToNull(command.optionSetCode());
        List<OptionCreate> options = command.options() == null ? List.of() : command.options();
        String fieldKey = nextKey(existing);
        if (type.hasOptionSet()) {
            if (optionSetCode != null && !options.isEmpty()) {
                throw bad("沿用已有选项集时不能再带新选项");
            }
            if (optionSetCode != null) {
                if (mapper.findOptionSet(optionSetCode) == null) {
                    throw bad("选项集不存在：" + optionSetCode);
                }
            } else if (options.isEmpty()) {
                throw bad("单选 / 下拉 / 多选字段必须给选项（新建选项集，或沿用已有选项集）");
            } else {
                optionSetCode = newOptionSetCode(fieldKey);
            }
        } else if (optionSetCode != null || !options.isEmpty()) {
            throw bad("该字段不是选项型字段，不能配置选项");
        }
        validateOptions(options);

        // 5. 落库
        mapper.insertField(
                form.code(),
                fieldKey,
                fieldKey,
                label,
                categoryKey,
                type.code(),
                unit,
                decimals,
                hardRange,
                softRange,
                optionSetCode,
                required,
                null,
                null,
                null,
                sensitive,
                "json",
                help,
                sortNo,
                FieldDictStatus.ENABLED,
                operator);
        if (!options.isEmpty()) {
            mapper.insertOptionSet(optionSetCode, label);
            int position = 0;
            for (OptionCreate option : options) {
                position++;
                mapper.insertOptionFull(
                        optionSetCode,
                        option.code(),
                        option.label().trim(),
                        option.ordinal(),
                        Boolean.TRUE.equals(option.exclusive()),
                        Boolean.TRUE.equals(option.needsDetail()),
                        null,
                        position * 10,
                        FieldDictStatus.ENABLED,
                        operator);
            }
        }

        FieldRow saved = mapper.findField(form.code(), fieldKey);
        FieldDictionaryService.FieldView view =
                dictionary.toView(saved, form.name(), categoryLabels);
        audit.append(
                AuditEntry.operation("form", "FIELD_DICT_CREATE")
                        .objectType("FE_FIELD")
                        .objectId(form.code() + "." + fieldKey)
                        .description(
                                "新建字段字典："
                                        + form.code()
                                        + "."
                                        + fieldKey
                                        + "（"
                                        + label
                                        + "，类型 "
                                        + type.code()
                                        + (sensitive ? "，敏感字段" : "")
                                        + (optionSetCode != null ? "，选项集 " + optionSetCode : "")
                                        + "）")
                        .afterJson(snapshotOf(view))
                        .build());
        // A-FLD-009：变更记录（新建只有后值），与审计双写
        mapper.insertFieldDictLog(
                form.code(), fieldKey, "FIELD_CREATE", null, snapshotOf(view), operator);
        return view;
    }

    // ---------------------------------------------------------------- 内部

    /**
     * 下一个稳定键：表单内形如 {@code fNNN} 的最大序号加 1，补足三位（超过 999 不截断）；没有这种键时从 {@code f001} 起。 与现有字典的编号习惯一致（医院 A
     * 的 f001–f267、报告单字段集各自从 f001 起）。
     */
    static String nextKey(List<FieldRow> existing) {
        int max = 0;
        for (FieldRow row : existing) {
            Matcher matcher = NUMBERED_KEY.matcher(row.fieldKey());
            if (matcher.matches()) {
                max = Math.max(max, Integer.parseInt(matcher.group(1)));
            }
        }
        return "f" + String.format("%0" + KEY_WIDTH + "d", max + 1);
    }

    /** 新选项集的编码：{@code auto_} + 稳定键；已有同名集（例如导入时手工建过）时追加序号。 */
    private String newOptionSetCode(String fieldKey) {
        String base = OPTION_SET_PREFIX + fieldKey;
        String code = base;
        for (int attempt = 2; mapper.findOptionSet(code) != null; attempt++) {
            code = base + "_" + attempt;
        }
        return code;
    }

    /** 选项项：编码必填且不重复、显示名必填 ≤128、序数不为负。 */
    private static void validateOptions(List<OptionCreate> options) {
        Set<Integer> seen = new HashSet<>();
        for (OptionCreate option : options) {
            if (option == null || option.code() == null) {
                throw bad("选项编码必填（整数）");
            }
            if (!seen.add(option.code())) {
                throw bad("选项编码重复：" + option.code());
            }
            requireLabel(option.label());
            if (option.ordinal() != null && option.ordinal() < 0) {
                throw bad("选项序数不能为负数：" + option.ordinal());
            }
        }
    }

    /** 变更记录与审计用的快照（与导入的快照同字段，另带选项清单供变更记录弹窗展示）。 */
    private String snapshotOf(FieldDictionaryService.FieldView view) {
        Map<String, Object> snapshot = new LinkedHashMap<>();
        snapshot.put("label", view.label());
        snapshot.put("categoryKey", view.categoryKey());
        snapshot.put("type", view.type());
        snapshot.put("unit", view.unit());
        snapshot.put("decimals", view.decimals());
        snapshot.put("hardRange", view.hardRange());
        snapshot.put("softRange", view.softRange());
        snapshot.put("required", view.required());
        snapshot.put("sensitive", view.sensitive());
        snapshot.put("storage", view.storage());
        snapshot.put("help", view.help());
        snapshot.put("sortNo", view.sortNo());
        snapshot.put("status", view.status());
        snapshot.put(
                "options",
                view.options().stream()
                        .map(option -> option.code() + "=" + option.label())
                        .toList());
        return writeJson(snapshot);
    }

    /** 范围 JSON（{min,max}，空端不限制）；下限大于上限 40001。 */
    private String rangeOf(Double min, Double max, String name) {
        if (min == null && max == null) {
            return null;
        }
        if (min != null && max != null && min > max) {
            throw bad(name + "的下限不能大于上限");
        }
        Map<String, Object> range = new LinkedHashMap<>();
        range.put("min", min);
        range.put("max", max);
        return writeJson(range);
    }

    private static String requireLabel(String label) {
        if (label == null || label.isBlank()) {
            throw bad("显示名不能为空");
        }
        if (label.trim().length() > LABEL_MAX) {
            throw bad("显示名不能超过 " + LABEL_MAX + " 字");
        }
        return label.trim();
    }

    private static String optionalLength(String value, int max, String field) {
        if (value == null || value.isBlank()) {
            return null;
        }
        if (value.trim().length() > max) {
            throw bad(field + "不能超过 " + max + " 字");
        }
        return value.trim();
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private String writeJson(Object value) {
        try {
            return json.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("字段元数据 JSON 序列化失败", e);
        }
    }

    private static ApiException bad(String message) {
        return new ApiException(400, 40001, message);
    }
}
