package com.crdp.form.field.app;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.crdp.form.field.app.FieldCreateService.FieldCreateCommand;
import com.crdp.form.field.app.FieldCreateService.OptionCreate;
import com.crdp.form.field.app.FieldDictionaryService.FieldView;
import com.crdp.form.field.infra.mapper.FieldRow;
import com.crdp.form.field.infra.mapper.FormFieldMapper;
import com.crdp.form.field.infra.mapper.FormFieldMapper.OptionSetRow;
import com.crdp.form.field.infra.mapper.FormRow;
import com.crdp.framework.audit.AuditEntry;
import com.crdp.framework.audit.AuditLogger;
import com.crdp.framework.security.ScopeSnapshot;
import com.crdp.framework.security.SessionPrincipal;
import com.crdp.framework.web.ApiException;
import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

/**
 * RS-28 · 界面新建字段单元测试（验收原文：不用 Excel 也能新增字段并发布版本；发布走既有接口，不在这里）。
 *
 * <p>锁定：稳定键按表单内 {@code fNNN} 最大序号加 1 生成、字段编码 = 稳定键、存储方式固定 json、状态启用；医院会话带 敏感标记 40001、租户视角会话可以；表单没有
 * JSON 存储的字段 40001、表单已停用 40001、表单不存在 40400；派生类型 40001；单位 / 小数位 / 范围只对数值类型生效；选项型沿用已有选项集或新建（编码 auto_
 * + 稳定键，撞名追加序号），其他 类型不能带；排序缺省排到分类末尾；表单行锁先于落库；写 FIELD_DICT_CREATE 审计与 FIELD_CREATE 变更记录。全部虚构数据。
 */
@ExtendWith(MockitoExtension.class)
class FieldCreateServiceTest {

    private final FormFieldMapper mapper = mock(FormFieldMapper.class);
    private final AuditLogger audit = mock(AuditLogger.class);

    private final FieldDictionaryService dictionary = new FieldDictionaryService(mapper, audit);
    private final FieldCreateService service = new FieldCreateService(mapper, dictionary, audit);

    private static final String FORM = "A_BASELINE";
    private static final String CATEGORIES =
            "[{\"key\":\"basic\",\"label\":\"基本信息\",\"sortNo\":10},"
                    + "{\"key\":\"echo\",\"label\":\"超声检查\",\"sortNo\":40}]";
    private static final String HELP = "示例：超出提示范围黄色提示，超出拦截范围不可保存";

    private static final FormRow BASELINE =
            new FormRow(1L, FORM, "基线档案（示例）", "BASELINE", 1, CATEGORIES, "ENABLED");

    @BeforeEach
    void login() {
        loginAs("HOSPITAL", List.of("followup:field:create"));
    }

    @AfterEach
    void logout() {
        SecurityContextHolder.clearContext();
    }

    private static void loginAs(String sessionType, List<String> permissions) {
        SecurityContextHolder.getContext()
                .setAuthentication(
                        new UsernamePasswordAuthenticationToken(
                                principal(sessionType, permissions), null, List.of()));
    }

    private static SessionPrincipal principal(String sessionType, List<String> permissions) {
        return new SessionPrincipal(
                "token",
                sessionType,
                1L,
                "demoa",
                "医院 A（示例）",
                7L,
                "nurse.demo",
                "张医生（示例）",
                List.of("TENANT_ADMIN"),
                List.of(),
                permissions,
                List.of("followup"),
                1L,
                ScopeSnapshot.allowAll(),
                false,
                null,
                "127.0.0.1",
                0L,
                0L,
                0L,
                0L,
                null);
    }

    // ---------------------------------------------------------------- 夹具

    /** fe_field 种子形态（数值、JSON 存储）。 */
    private static FieldRow row(String key, String category, int sortNo) {
        return new FieldRow(
                (long) key.hashCode(),
                FORM,
                key,
                "col_" + key,
                "字段 " + key + "（示例）",
                category,
                "number",
                null,
                null,
                null,
                null,
                null,
                null,
                false,
                false,
                null,
                null,
                null,
                false,
                "json",
                null,
                sortNo,
                "ENABLED",
                null,
                LocalDateTime.of(2027, 2, 15, 9, 0));
    }

    /** 落库后的回读行（findField 的桩）：与传入的落库参数一致。 */
    private static FieldRow saved(
            String key,
            String label,
            String categoryKey,
            String type,
            boolean sensitive,
            String optionSetCode) {
        return new FieldRow(
                900L,
                FORM,
                key,
                key,
                label,
                categoryKey,
                type,
                null,
                null,
                null,
                null,
                optionSetCode,
                null,
                false,
                false,
                null,
                null,
                null,
                sensitive,
                "json",
                null,
                10,
                "ENABLED",
                7L,
                LocalDateTime.of(2027, 2, 15, 9, 0));
    }

    private void givenForm(FieldRow... existing) {
        lenient().when(mapper.findForm(FORM)).thenReturn(BASELINE);
        lenient().when(mapper.lockForm(FORM)).thenReturn(FORM);
        lenient().when(mapper.findFields(FORM, null)).thenReturn(List.of(existing));
        lenient().when(mapper.findOptions(anyString())).thenReturn(List.of());
    }

    private static FieldCreateCommand numberCommand() {
        return new FieldCreateCommand(
                FORM,
                "basic",
                "示例数值字段（示例）",
                "number",
                "mm",
                1,
                0d,
                500d,
                50d,
                300d,
                true,
                false,
                HELP,
                null,
                null,
                null);
    }

    private static FieldCreateCommand commandOfType(String type, String unit, String help) {
        return new FieldCreateCommand(
                FORM, "basic", "示例（示例）", type, unit, null, null, null, null, null, false, null,
                help, null, null, null);
    }

    private static FieldCreateCommand commandWithRange(
            Double hardMin, Double hardMax, Double softMin, Double softMax) {
        return new FieldCreateCommand(
                FORM,
                "basic",
                "示例数值（示例）",
                "number",
                null,
                null,
                hardMin,
                hardMax,
                softMin,
                softMax,
                false,
                null,
                null,
                null,
                null,
                null);
    }

    private static FieldCreateCommand commandOfOptionType(
            String optionSetCode, List<OptionCreate> options) {
        return new FieldCreateCommand(
                FORM,
                "basic",
                "示例选项（示例）",
                "select",
                null,
                null,
                null,
                null,
                null,
                null,
                false,
                null,
                null,
                null,
                optionSetCode,
                options);
    }

    private static void assert40001(ApiException ex, String part) {
        assertEquals(40001, ex.code(), "错误码");
        assertNotNull(ex.getMessage());
        assertTrue(ex.getMessage().contains(part), () -> "提示语应含「" + part + "」：" + ex.getMessage());
    }

    /** 校验失败时一行都没落（字段、选项集、选项、审计、变更记录）。 */
    private void verifyNothingWritten() {
        verify(mapper, never())
                .insertField(
                        any(),
                        any(),
                        any(),
                        any(),
                        any(),
                        any(),
                        any(),
                        any(),
                        any(),
                        any(),
                        any(),
                        anyBoolean(),
                        any(),
                        any(),
                        any(),
                        anyBoolean(),
                        any(),
                        any(),
                        anyInt(),
                        any(),
                        any());
        verify(mapper, never()).insertOptionSet(any(), any());
        verify(mapper, never()).insertFieldDictLog(any(), any(), any(), any(), any(), any());
        verify(audit, never()).append(any());
    }

    // ---------------------------------------------------------------- 稳定键

    @Test
    void nextKeyContinuesAfterTheLargestNumberedKeyOfTheForm() {
        assertEquals(
                "f013",
                FieldCreateService.nextKey(
                        List.of(row("f012", "basic", 10), row("f003", "echo", 20))));
        // 不是 fNNN 形态的键（如医院 C 的驼峰键）不参与序号
        assertEquals(
                "f003",
                FieldCreateService.nextKey(
                        List.of(row("f002", "basic", 10), row("birthDate", "echo", 20))));
        assertEquals("f001", FieldCreateService.nextKey(List.of()));
        // 超过 999 不截断
        assertEquals("f1000", FieldCreateService.nextKey(List.of(row("f999", "basic", 10))));
    }

    // ---------------------------------------------------------------- 新增字段全列落库

    @Test
    void createsJsonFieldWithGeneratedKeyAndLogsAuditAndChangeRecord() {
        givenForm(row("f001", "basic", 10), row("f012", "basic", 40), row("f003", "echo", 20));
        when(mapper.findField(FORM, "f013"))
                .thenReturn(saved("f013", "示例数值字段（示例）", "basic", "number", false, null));

        FieldView view = service.create(numberCommand());

        assertEquals("f013", view.key(), "稳定键 = 最大序号加 1");
        assertEquals("f013", view.code(), "字段编码 = 稳定键");
        assertEquals("基本信息", view.categoryLabel());
        assertEquals("json", view.storage());
        assertEquals("ENABLED", view.status());
        assertFalse(view.sensitive());

        // 表单行锁先于落库；键、编码、类型、存储方式只在这里落定
        InOrder order = inOrder(mapper);
        order.verify(mapper).lockForm(FORM);
        order.verify(mapper)
                .insertField(
                        eq(FORM),
                        eq("f013"),
                        eq("f013"),
                        eq("示例数值字段（示例）"),
                        eq("basic"),
                        eq("number"),
                        eq("mm"),
                        eq(1),
                        eq("{\"min\":0.0,\"max\":500.0}"),
                        eq("{\"min\":50.0,\"max\":300.0}"),
                        isNull(),
                        eq(true),
                        isNull(),
                        isNull(),
                        isNull(),
                        eq(false),
                        eq("json"),
                        eq(HELP),
                        eq(50),
                        eq("ENABLED"),
                        eq(7L));
        verify(mapper, never()).insertOptionSet(anyString(), anyString());

        ArgumentCaptor<AuditEntry> captor = ArgumentCaptor.forClass(AuditEntry.class);
        verify(audit).append(captor.capture());
        AuditEntry entry = captor.getValue();
        assertEquals("FIELD_DICT_CREATE", entry.action());
        assertEquals("FE_FIELD", entry.objectType());
        assertEquals("A_BASELINE.f013", entry.objectId());
        assertTrue(entry.description().contains("示例数值字段（示例）"), entry.description());
        assertTrue(entry.afterJson().contains("\"sensitive\":false"), entry.afterJson());

        ArgumentCaptor<String> after = ArgumentCaptor.forClass(String.class);
        verify(mapper)
                .insertFieldDictLog(
                        eq(FORM),
                        eq("f013"),
                        eq("FIELD_CREATE"),
                        isNull(),
                        after.capture(),
                        eq(7L));
        assertTrue(after.getValue().contains("\"label\":\"示例数值字段（示例）\""), after.getValue());
    }

    @Test
    void explicitSortNoWinsOverTheCategoryEnd() {
        givenForm(row("f001", "basic", 10));
        when(mapper.findField(FORM, "f002"))
                .thenReturn(saved("f002", "示例日期字段（示例）", "basic", "date", false, null));

        FieldView view =
                service.create(
                        new FieldCreateCommand(
                                FORM,
                                "basic",
                                "示例日期字段（示例）",
                                "date",
                                null,
                                null,
                                null,
                                null,
                                null,
                                null,
                                false,
                                null,
                                null,
                                5,
                                null,
                                null));

        // 视图里的排序来自 findField 的桩；排序以落库参数为准
        verify(mapper)
                .insertField(
                        eq(FORM),
                        eq("f002"),
                        eq("f002"),
                        eq("示例日期字段（示例）"),
                        eq("basic"),
                        eq("date"),
                        isNull(),
                        isNull(),
                        isNull(),
                        isNull(),
                        isNull(),
                        eq(false),
                        isNull(),
                        isNull(),
                        isNull(),
                        eq(false),
                        eq("json"),
                        isNull(),
                        eq(5),
                        eq("ENABLED"),
                        eq(7L));
    }

    // ---------------------------------------------------------------- 平台侧与敏感标记

    @Test
    void hospitalSessionCannotSetSensitiveFlag() {
        givenForm(row("f001", "basic", 10));
        FieldCreateCommand base = numberCommand();
        FieldCreateCommand sensitive =
                new FieldCreateCommand(
                        base.formCode(),
                        base.categoryKey(),
                        base.label(),
                        base.type(),
                        base.unit(),
                        base.decimals(),
                        base.hardMin(),
                        base.hardMax(),
                        base.softMin(),
                        base.softMax(),
                        base.required(),
                        true,
                        base.help(),
                        base.sortNo(),
                        base.optionSetCode(),
                        base.options());

        ApiException ex = assertThrows(ApiException.class, () -> service.create(sensitive));

        assert40001(ex, "敏感标记只能由平台侧设置");
        verifyNothingWritten();
    }

    @Test
    void tenantViewSessionMayCreateSensitiveField() {
        loginAs("TENANT_VIEW", List.of());
        givenForm(row("f001", "basic", 10));
        when(mapper.findField(FORM, "f002"))
                .thenReturn(saved("f002", "示例敏感字段（示例）", "basic", "text", true, null));

        FieldView view =
                service.create(
                        new FieldCreateCommand(
                                FORM,
                                "basic",
                                "示例敏感字段（示例）",
                                "text",
                                null,
                                null,
                                null,
                                null,
                                null,
                                null,
                                false,
                                true,
                                null,
                                null,
                                null,
                                null));

        assertTrue(view.sensitive());
        verify(mapper)
                .insertField(
                        eq(FORM),
                        eq("f002"),
                        eq("f002"),
                        eq("示例敏感字段（示例）"),
                        eq("basic"),
                        eq("text"),
                        isNull(),
                        isNull(),
                        isNull(),
                        isNull(),
                        isNull(),
                        eq(false),
                        isNull(),
                        isNull(),
                        isNull(),
                        eq(true),
                        eq("json"),
                        isNull(),
                        eq(20),
                        eq("ENABLED"),
                        eq(7L));
    }

    // ---------------------------------------------------------------- 校验

    @Test
    void rejectsFormsWithoutJsonStorageDisabledFormsAndUnknownForms() {
        givenForm(
                new FieldRow(
                        11L,
                        FORM,
                        "f001",
                        "col_f001",
                        "手术日期（示例）",
                        "basic",
                        "date",
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        false,
                        true,
                        null,
                        null,
                        null,
                        false,
                        "column",
                        null,
                        10,
                        "ENABLED",
                        null,
                        LocalDateTime.of(2027, 2, 15, 9, 0)));
        assert40001(
                assertThrows(ApiException.class, () -> service.create(numberCommand())), "不能新建字段");

        givenForm(row("f001", "basic", 10));
        lenient()
                .when(mapper.findForm(FORM))
                .thenReturn(
                        new FormRow(1L, FORM, "基线档案（示例）", "BASELINE", 1, CATEGORIES, "DISABLED"));
        assert40001(
                assertThrows(ApiException.class, () -> service.create(numberCommand())), "表单已停用");

        ApiException missing =
                assertThrows(
                        ApiException.class,
                        () ->
                                service.create(
                                        new FieldCreateCommand(
                                                "NOPE", "basic", "示例（示例）", "text", null, null, null,
                                                null, null, null, false, null, null, null, null,
                                                null)));
        assertEquals(40400, missing.code(), "表单不存在 40400");
        verifyNothingWritten();
    }

    @Test
    void rejectsDerivedTypeBecauseFormulasComeWithTheDesigner() {
        givenForm(row("f001", "basic", 10));

        assert40001(
                assertThrows(
                        ApiException.class,
                        () -> service.create(commandOfType("derived", null, null))),
                "派生字段不能在这里新建");
        verifyNothingWritten();
    }

    @Test
    void rejectsUnknownTypeBadCategoryAndNumericMetadataOnOtherTypes() {
        givenForm(row("f001", "basic", 10));

        assert40001(
                assertThrows(
                        ApiException.class,
                        () -> service.create(commandOfType("nope", null, null))),
                "类型只认");

        ApiException category =
                assertThrows(
                        ApiException.class,
                        () ->
                                service.create(
                                        new FieldCreateCommand(
                                                FORM, "nowhere", "示例（示例）", "text", null, null, null,
                                                null, null, null, false, null, null, null, null,
                                                null)));
        assert40001(category, "分类不在表单分类中");
        assertTrue(category.getMessage().contains("basic、echo"), category.getMessage());

        // 单位、小数位、拦截范围、提示范围只属于数值字段
        assert40001(
                assertThrows(
                        ApiException.class,
                        () -> service.create(commandOfType("text", "mm", null))),
                "只有数值字段才能设置单位");
        assert40001(
                assertThrows(
                        ApiException.class,
                        () ->
                                service.create(
                                        new FieldCreateCommand(
                                                FORM,
                                                "basic",
                                                "示例日期（示例）",
                                                "date",
                                                null,
                                                null,
                                                0d,
                                                10d,
                                                null,
                                                null,
                                                false,
                                                null,
                                                null,
                                                null,
                                                null,
                                                null))),
                "只有数值字段才能设置单位");
        verifyNothingWritten();
    }

    @Test
    void rejectsInvertedAndNegativeNumericMetadata() {
        givenForm(row("f001", "basic", 10));

        assert40001(
                assertThrows(
                        ApiException.class,
                        () -> service.create(commandWithRange(500d, 0d, null, null))),
                "拦截范围的下限不能大于上限");
        assert40001(
                assertThrows(
                        ApiException.class,
                        () -> service.create(commandWithRange(null, null, 300d, 50d))),
                "提示范围的下限不能大于上限");
        ApiException negative =
                assertThrows(
                        ApiException.class,
                        () ->
                                service.create(
                                        new FieldCreateCommand(
                                                FORM, "basic", "示例（示例）", "number", null, -1, null,
                                                null, null, null, false, null, null, null, null,
                                                null)));
        assert40001(negative, "小数位须为 0–6 的整数");
        verifyNothingWritten();
    }

    @Test
    void rejectsBlankLabelAndOverlongText() {
        givenForm(row("f001", "basic", 10));
        assert40001(
                assertThrows(
                        ApiException.class,
                        () ->
                                service.create(
                                        new FieldCreateCommand(
                                                FORM, "basic", "  ", "text", null, null, null, null,
                                                null, null, false, null, null, null, null, null))),
                "显示名不能为空");
        assert40001(
                assertThrows(
                        ApiException.class,
                        () -> service.create(commandOfType("text", null, "字".repeat(501)))),
                "帮助说明不能超过 500 字");
        verifyNothingWritten();
    }

    // ---------------------------------------------------------------- 选项

    @Test
    void optionFieldCreatesItsOwnOptionSetNamedAfterTheField() {
        givenForm(row("f001", "basic", 10));
        when(mapper.findField(FORM, "f002"))
                .thenReturn(saved("f002", "示例单选字段（示例）", "basic", "radio", false, "auto_f002"));

        service.create(
                new FieldCreateCommand(
                        FORM,
                        "basic",
                        "示例单选字段（示例）",
                        "radio",
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        false,
                        null,
                        null,
                        null,
                        null,
                        List.of(
                                new OptionCreate(0, "否（示例）", null, false, false),
                                new OptionCreate(1, "是（示例）", 2, true, false))));

        verify(mapper)
                .insertField(
                        eq(FORM),
                        eq("f002"),
                        eq("f002"),
                        eq("示例单选字段（示例）"),
                        eq("basic"),
                        eq("radio"),
                        isNull(),
                        isNull(),
                        isNull(),
                        isNull(),
                        eq("auto_f002"),
                        eq(false),
                        isNull(),
                        isNull(),
                        isNull(),
                        eq(false),
                        eq("json"),
                        isNull(),
                        eq(20),
                        eq("ENABLED"),
                        eq(7L));
        verify(mapper).insertOptionSet("auto_f002", "示例单选字段（示例）");
        verify(mapper)
                .insertOptionFull(
                        eq("auto_f002"),
                        eq(0),
                        eq("否（示例）"),
                        isNull(),
                        eq(false),
                        eq(false),
                        isNull(),
                        eq(10),
                        eq("ENABLED"),
                        eq(7L));
        verify(mapper)
                .insertOptionFull(
                        eq("auto_f002"),
                        eq(1),
                        eq("是（示例）"),
                        eq(2),
                        eq(true),
                        eq(false),
                        isNull(),
                        eq(20),
                        eq("ENABLED"),
                        eq(7L));
    }

    @Test
    void optionSetCodeSuffixesWhenTheGeneratedOneIsTaken() {
        givenForm(row("f001", "basic", 10));
        when(mapper.findOptionSet("auto_f002"))
                .thenReturn(new OptionSetRow(5L, "auto_f002", "已占用（示例）"));
        when(mapper.findOptionSet("auto_f002_2")).thenReturn(null);
        when(mapper.findField(FORM, "f002"))
                .thenReturn(saved("f002", "示例单选字段（示例）", "basic", "radio", false, "auto_f002_2"));

        service.create(
                new FieldCreateCommand(
                        FORM,
                        "basic",
                        "示例单选字段（示例）",
                        "radio",
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        false,
                        null,
                        null,
                        null,
                        null,
                        List.of(new OptionCreate(1, "是（示例）", null, false, false))));

        verify(mapper).insertOptionSet("auto_f002_2", "示例单选字段（示例）");
    }

    @Test
    void optionFieldMayReuseAnExistingOptionSet() {
        givenForm(row("f001", "basic", 10));
        when(mapper.findOptionSet("a_yesno")).thenReturn(new OptionSetRow(9L, "a_yesno", "是否（示例）"));
        when(mapper.findField(FORM, "f002"))
                .thenReturn(saved("f002", "示例是否字段（示例）", "basic", "radio", false, "a_yesno"));

        service.create(
                new FieldCreateCommand(
                        FORM,
                        "basic",
                        "示例是否字段（示例）",
                        "radio",
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        false,
                        null,
                        null,
                        null,
                        "a_yesno",
                        null));

        verify(mapper, never()).insertOptionSet(anyString(), anyString());
        verify(mapper)
                .insertField(
                        eq(FORM),
                        eq("f002"),
                        eq("f002"),
                        eq("示例是否字段（示例）"),
                        eq("basic"),
                        eq("radio"),
                        isNull(),
                        isNull(),
                        isNull(),
                        isNull(),
                        eq("a_yesno"),
                        eq(false),
                        isNull(),
                        isNull(),
                        isNull(),
                        eq(false),
                        eq("json"),
                        isNull(),
                        eq(20),
                        eq("ENABLED"),
                        eq(7L));
    }

    @Test
    void rejectsOptionMismatches() {
        givenForm(row("f001", "basic", 10));

        assert40001(
                assertThrows(
                        ApiException.class, () -> service.create(commandOfOptionType(null, null))),
                "必须给选项");
        assert40001(
                assertThrows(
                        ApiException.class,
                        () -> service.create(commandOfOptionType("nope_set", null))),
                "选项集不存在");
        assert40001(
                assertThrows(
                        ApiException.class,
                        () ->
                                service.create(
                                        commandOfOptionType(
                                                "a_yesno",
                                                List.of(
                                                        new OptionCreate(
                                                                1, "是（示例）", null, false, false))))),
                "沿用已有选项集时不能再带新选项");
        assert40001(
                assertThrows(
                        ApiException.class,
                        () ->
                                service.create(
                                        commandOfOptionType(
                                                null,
                                                List.of(
                                                        new OptionCreate(
                                                                1, "甲（示例）", null, false, false),
                                                        new OptionCreate(
                                                                1, "乙（示例）", null, false, false))))),
                "选项编码重复");
        assert40001(
                assertThrows(
                        ApiException.class,
                        () ->
                                service.create(
                                        commandOfOptionType(
                                                null,
                                                List.of(
                                                        new OptionCreate(
                                                                1, " ", null, false, false))))),
                "显示名不能为空");
        // 是否类与其他非选项型不能带选项
        assert40001(
                assertThrows(
                        ApiException.class,
                        () ->
                                service.create(
                                        new FieldCreateCommand(
                                                FORM,
                                                "basic",
                                                "示例是否（示例）",
                                                "boolean",
                                                null,
                                                null,
                                                null,
                                                null,
                                                null,
                                                null,
                                                false,
                                                null,
                                                null,
                                                null,
                                                null,
                                                List.of(
                                                        new OptionCreate(
                                                                1, "是（示例）", null, false, false))))),
                "不是选项型字段");
        verifyNothingWritten();
    }
}
