#!/usr/bin/env python3
"""核心基表访问防漂移校验（F8，ADR 0009 / ADR 0010）。

背景：研究入组、研究任务、研究记录和研究报告单与普通数据共用基表（fu_enrollment、fu_task、fu_record、
rpt_report 及其三张子表）。普通业务统一经 fu_legacy_* / rpt_legacy_* 视图访问——视图只含研究归属为空的行，
并登记在 ControlledTables 里受数据范围改写。普通代码若直接查基表，研究数据会绕过
「项目成员 ∩ 院内患者范围」的授权，出现在列表、统计和通知里。

规则（违例即退出非 0；已评估的例外登记在 ALLOWLIST，带原因）：
1. 普通代码的查询语句不得引用基表，应改用对应的 legacy 视图。插入和按条件的更新 / 删除写入基表是允许的：
   新建的普通数据本来就落基表，研究列留空即自动归入视图。
2. 普通代码不得直接引用 rs_* 表或视图；科研数据只经科研子域的应用接口和它对外提供的只读视图访问。
3. 随访目录的迁移脚本（db/tenant/followup）不得引用 rs_*：那是科研目录（db/tenant/research）的脚本。
4. 给基表加列的迁移必须同时重建对应的 legacy 视图：视图用 SELECT * 定义，列在建视图时展开，
   只加列不重建，普通代码就看不到新列。

用法：仓库根运行 python3 scripts/check_legacy_view_usage.py；python3 scripts/check_legacy_view_usage.py --selftest
用临时目录验证四条规则都能拦住违例。扫描范围是 backend/*/src/main/java 与租户库迁移目录，不含测试。

主仓库：https://github.com/icedkong/crdp-platform
"""

from __future__ import annotations

import re
import sys
import tempfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
BACKEND = ROOT / "backend"
TENANT_DB = BACKEND / "crdp-server" / "src/main/resources/db/tenant"

# 基表 → 普通代码应使用的视图
BASE_TABLES: dict[str, str] = {
    "fu_enrollment": "fu_legacy_enrollment",
    "fu_task": "fu_legacy_task",
    "fu_record": "fu_legacy_record",
    "rpt_report": "rpt_legacy_report",
    "rpt_report_link": "rpt_legacy_report_link",
    "rpt_report_file": "rpt_legacy_report_file",
    "rpt_indicator_value": "rpt_legacy_indicator_value",
}
# 长名在前，避免 rpt_report 吞掉 rpt_report_link
_BASE_TABLE = re.compile(
    r"(?<![A-Za-z0-9_])(" + "|".join(sorted(BASE_TABLES, key=len, reverse=True)) + r")(?![A-Za-z0-9_])"
)
_RS_OBJECT = re.compile(r"(?<![A-Za-z0-9_])rs_[a-z0-9_]+(?![A-Za-z0-9_])")

# 普通代码里允许引用基表或 rs_* 的位置（路径相对 backend/<模块>/src/main/java/com/crdp/）。新增例外必须在 PR 里写明理由。
ALLOWLIST: dict[str, str] = {
    # 科研子域自己的 Mapper：研究数据就在基表里，按项目授权读写
    "followup/research/infra/mapper/": "科研子域：按项目授权读写基表",
    # 科研功能落在各既有子域里的 Mapper（RS-07 / RS-10 / RS-12 / RS-13），不在 research 包下
    "followup/task/infra/mapper/ResearchTaskSchedulingMapper.java": "科研任务排期：读写研究任务",
    "followup/report/infra/mapper/ResearchReportMapper.java": "研究报告：读写研究报告单",
    "followup/stats/infra/mapper/ResearchStatsMapper.java": "研究统计：按项目范围读取研究记录",
    "followup/notice/infra/mapper/ResearchNoticeMapper.java": "研究通知：按 rs_notice_task_access 判断研究任务的可见性",
    "followup/notice/infra/mapper/NoticeMessageMapper.java": "通知子域共用 Mapper：research 分支经 rs_notice_task_access 取研究任务",
    "followup/notice/infra/mapper/NotifySendLogMapper.java": "通知子域共用 Mapper：research 分支经 rs_notice_task_access 取研究任务",
    # 平台端模块开通 / 关闭的影响评估：按租户整体计数，不返回患者行，也不经数据范围改写
    "server/platform/TenantModuleService.java": "模块关闭影响评估：按租户整体统计未结任务数",
    "server/platform/TenantLifecycleService.java": "租户停用 / 注销影响评估：按租户整体统计未结任务数",
}

_SQL_ANNOTATION = re.compile(r'@(Select|Update|Insert|Delete)\s*\(\s*((?:"(?:[^"\\]|\\.)*"\s*\+?\s*)+)\)', re.S)
_LITERAL = re.compile(r'"((?:[^"\\]|\\.)*)"')
_TEXT_BLOCK = re.compile(r'"""(.*?)"""', re.S)


def strip_comments(source: str) -> str:
    source = re.sub(r"/\*.*?\*/", "", source, flags=re.S)
    return re.sub(r"//[^\n]*", "", source)


def sql_fragments(source: str) -> list[str]:
    """取出文件里的 SQL 文本：注解 Mapper 的语句（拼接的字面量合并）与文本块。"""
    fragments: list[str] = []
    for match in _SQL_ANNOTATION.finditer(source):
        fragments.append(" ".join(_LITERAL.findall(match.group(2))))
    fragments.extend(match.group(1) for match in _TEXT_BLOCK.finditer(source))
    return [fragment for fragment in fragments if fragment.strip()]


def is_query(sql: str) -> bool:
    head = re.sub(r"^\s*[\s(]+", "", sql).strip().upper()
    return head.startswith(("SELECT", "WITH")) or "SELECT" in sql.upper()[:200]


def allowed(relpath: str) -> str | None:
    for key, reason in ALLOWLIST.items():
        if key in relpath:
            return reason
    return None


def check_java() -> list[str]:
    failures: list[str] = []
    accepted = 0
    for module in sorted(BACKEND.glob("*/src/main/java")):
        if not module.is_dir():
            continue
        prefix = str(module) + "/com/crdp/"
        for path in sorted(module.rglob("*.java")):
            relpath = str(path).removeprefix(prefix)
            reason = allowed(relpath)
            if reason and relpath.endswith(("ControlledTables.java",)):
                continue
            for sql in sql_fragments(strip_comments(path.read_text(encoding="utf-8"))):
                bases = sorted(set(_BASE_TABLE.findall(sql)))
                rs_objects = sorted(set(_RS_OBJECT.findall(sql)))
                hits_base = is_query(sql) and bases
                if not hits_base and not rs_objects:
                    continue
                where = f"{relpath}: {sql.strip()[:100]!r}"
                if reason:
                    accepted += 1
                    continue
                if hits_base:
                    failures.append(
                        f"{where}\n      普通代码的查询直接引用基表 {bases}，"
                        f"应改用 {[BASE_TABLES[t] for t in bases]}（规则 1）"
                    )
                if rs_objects:
                    failures.append(
                        f"{where}\n      普通代码直接引用科研对象 {rs_objects}，"
                        "应经科研子域的应用接口或它对外的只读视图（规则 2）"
                    )
    if accepted:
        print(f"已登记例外命中的语句 {accepted} 处（见 ALLOWLIST）。")
    return failures


def check_followup_migrations() -> list[str]:
    failures: list[str] = []
    for path in sorted((TENANT_DB / "followup").glob("V*.sql")):
        text = path.read_text(encoding="utf-8")
        for line_no, line in enumerate(text.splitlines(), 1):
            if line.lstrip().startswith("--"):
                continue
            objects = sorted(set(_RS_OBJECT.findall(line)))
            if objects:
                failures.append(
                    f"db/tenant/followup/{path.name}:{line_no}: 随访目录的脚本引用了科研对象 {objects}（规则 3）"
                )
    return failures


def check_view_rebuild() -> list[str]:
    """按版本顺序看随访与科研两个目录：视图建好后，再给它的基表加列就必须在同一脚本里重建视图。"""
    scripts: list[tuple[int, Path]] = []
    for directory in ("followup", "research"):
        for path in (TENANT_DB / directory).glob("V*.sql"):
            version = re.match(r"V(\d+)__", path.name)
            if version:
                scripts.append((int(version.group(1)), path))
    failures: list[str] = []
    created: set[str] = set()
    for _, path in sorted(scripts):
        text = "\n".join(
            line for line in path.read_text(encoding="utf-8").splitlines() if not line.lstrip().startswith("--")
        )
        recreated = set(re.findall(r"CREATE\s+(?:OR\s+REPLACE\s+)?(?:ALGORITHM\s*=\s*\w+\s+)?(?:SQL\s+SECURITY\s+\w+\s+)?VIEW\s+`?(\w+)`?", text, re.I))
        created |= recreated
        for alter in re.finditer(r"ALTER\s+TABLE\s+`?(\w+)`?\s+(.*?);", text, re.I | re.S):
            table, body = alter.group(1).lower(), alter.group(2)
            adds_column = re.search(r"\bADD\s+(?:COLUMN\s+)?(?!CONSTRAINT\b|INDEX\b|KEY\b|UNIQUE\b|PRIMARY\b|FOREIGN\b)\w+\s+\w", body, re.I)
            if not adds_column:
                continue
            for base, view in BASE_TABLES.items():
                if table == base and view in created and view not in recreated:
                    failures.append(
                        f"db/tenant/{path.parent.name}/{path.name}: 给 {base} 加了列，但没有重建视图 {view}；"
                        "视图用 SELECT * 定义，须在同一脚本里 CREATE OR REPLACE VIEW（规则 4）"
                    )
    return failures


def selftest() -> int:
    """在临时目录里造四类违例和三类合法写法，确认规则拦得住、又不误伤。"""
    global ROOT, BACKEND, TENANT_DB
    cases = []
    with tempfile.TemporaryDirectory() as tmp:
        base = Path(tmp)
        java = base / "backend/crdp-followup/src/main/java/com/crdp/followup/demo/infra/mapper"
        java.mkdir(parents=True)
        tenant = base / "backend/crdp-server/src/main/resources/db/tenant"
        (tenant / "followup").mkdir(parents=True)
        (tenant / "research").mkdir(parents=True)

        def run() -> list[str]:
            global ROOT, BACKEND, TENANT_DB
            (ROOT, BACKEND, TENANT_DB) = (base, base / "backend", tenant)
            import io, contextlib
            with contextlib.redirect_stdout(io.StringIO()):
                return check_java() + check_followup_migrations() + check_view_rebuild()

        violations = [
            ("普通 Mapper 直接 SELECT 基表", lambda: (java / "DemoMapper.java").write_text(
                '@Select("SELECT t.id FROM fu_task t WHERE t.id = #{id}")\ninterface A {}', encoding="utf-8"), "规则 1"),
            ("拼接的查询里 JOIN 基表", lambda: (java / "DemoMapper.java").write_text(
                '@Select("SELECT a.id FROM pt_patient a"\n + " JOIN fu_record r ON r.patient_id = a.id")\ninterface A {}', encoding="utf-8"), "规则 1"),
            ("普通代码引用 rs_* 视图", lambda: (java / "DemoMapper.java").write_text(
                '@Select("SELECT COUNT(*) FROM rs_enrollment_access")\ninterface A {}', encoding="utf-8"), "规则 2"),
            ("随访目录脚本引用 rs_*", lambda: ((tenant / "followup/V990__bad.sql").write_text(
                "ALTER TABLE fu_task ADD COLUMN x BIGINT;\nINSERT INTO rs_project (code) VALUES ('a');\n", encoding="utf-8"), (java / "DemoMapper.java").unlink(missing_ok=True)), "规则 3"),
            ("给基表加列但没重建视图", lambda: ((tenant / "followup/V991__cols.sql").write_text(
                "ALTER TABLE fu_task ADD COLUMN y BIGINT;\n", encoding="utf-8"), (tenant / "followup/V989__view.sql").write_text(
                "CREATE ALGORITHM=MERGE VIEW fu_legacy_task AS SELECT * FROM fu_task;\n", encoding="utf-8")), "规则 4"),
        ]
        ok = True
        for name, plant, rule in violations:
            for stale in java.glob("*.java"):
                stale.unlink()
            for stale in tenant.rglob("*.sql"):
                stale.unlink()
            plant()
            found = run()
            passed = any(rule in item for item in found)
            ok &= passed
            print(f"  [{'通过' if passed else '不符合预期'}] 应拦住：{name} → {'已拦住' if passed else '漏放'}")

        legit = [
            ("普通 Mapper 查询使用 legacy 视图", lambda: (java / "DemoMapper.java").write_text(
                '@Select("SELECT t.id FROM fu_legacy_task t WHERE t.id = #{id}")\ninterface A {}', encoding="utf-8")),
            ("普通 Mapper 向基表插入、按条件更新", lambda: (java / "DemoMapper.java").write_text(
                '@Insert("INSERT INTO fu_task (patient_id) VALUES (#{patientId})")\n@Update("UPDATE fu_task SET status = #{status} WHERE id = #{id}")\ninterface A {}', encoding="utf-8")),
            ("加列并在同一脚本重建视图", lambda: ((tenant / "followup/V989__view.sql").write_text(
                "CREATE VIEW fu_legacy_task AS SELECT * FROM fu_task;\n", encoding="utf-8"), (tenant / "followup/V990__cols.sql").write_text(
                "ALTER TABLE fu_task ADD COLUMN y BIGINT;\nCREATE OR REPLACE VIEW fu_legacy_task AS SELECT * FROM fu_task;\n", encoding="utf-8"))),
            ("只加约束或索引不触发规则 4", lambda: ((tenant / "followup/V989__view.sql").write_text(
                "CREATE VIEW fu_legacy_task AS SELECT * FROM fu_task;\n", encoding="utf-8"), (tenant / "followup/V990__idx.sql").write_text(
                "ALTER TABLE fu_task ADD INDEX idx_x (status), ADD CONSTRAINT fk_x FOREIGN KEY (node_id) REFERENCES fu_plan_node(id);\n", encoding="utf-8"))),
            ("视图建立之前给基表加列不触发规则 4", lambda: ((tenant / "followup/V989__cols.sql").write_text(
                "ALTER TABLE fu_task ADD COLUMN y BIGINT;\n", encoding="utf-8"), (tenant / "followup/V990__view.sql").write_text(
                "CREATE VIEW fu_legacy_task AS SELECT * FROM fu_task;\n", encoding="utf-8"))),
        ]
        for name, plant in legit:
            for stale in java.glob("*.java"):
                stale.unlink()
            for stale in tenant.rglob("*.sql"):
                stale.unlink()
            plant()
            found = run()
            ok &= not found
            print(f"  [{'通过' if not found else '不符合预期'}] 不应拦：{name}" + ("" if not found else f" → 误报 {found}"))
        return 0 if ok else 1


def main() -> int:
    if "--selftest" in sys.argv:
        print("自检：")
        return selftest()
    failures = check_java() + check_followup_migrations() + check_view_rebuild()
    if failures:
        print(f"发现 {len(failures)} 处违例，阻断合并（F8 / ADR 0009、0010）：")
        print("\n".join("  " + item for item in failures))
        print("\n处理：普通查询改用 fu_legacy_* / rpt_legacy_* 视图；确需直接访问的，在 ALLOWLIST 登记并写明理由。")
        return 1
    print("核心基表访问防漂移校验通过：普通代码只经 legacy 视图读基表，不直接引用 rs_*；随访目录脚本不引用科研对象；加列与视图重建同步。")
    return 0


if __name__ == "__main__":
    sys.exit(main())
