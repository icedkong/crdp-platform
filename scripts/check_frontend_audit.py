#!/usr/bin/env python3
"""前端生产依赖漏洞门禁（G7 / M3 审查，E01-T04「高危漏洞阻断合并」）。

跑 `pnpm audit --prod --audit-level high`（真实阻断，不是 `|| true`），HIGH / CRITICAL
即失败；已评估接受的例外按公告号登记在 ALLOWLIST（带原因，上线前清零）——例外之外
任何新高危都会把 CI 打红。仓库根运行：python3 scripts/check_frontend_audit.py

主仓库：https://github.com/icedkong/crdp-platform
"""

import json
import re
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
FRONTEND = ROOT / "frontend"

BLOCKING_SEVERITIES = {"high", "critical"}

# 已评估接受的例外（上线前清零；新增例外必须在 PR 里写明评估结论）。
# 每项是（评估结论，允许的引入路径前缀）：前缀为空串表示不限制路径；填了前缀，公告只在这条
# 依赖链上放行，同一个漏洞换了引入路径（例如进入运行时依赖）仍然判失败。
#
#   GHSA-mrhx-c7xc-m3w5  zod <4.6.6（high，可耗尽内存）：Vben 上游 packages/@core/ui-kit/form-ui
#   锁 zod v3（catalog ^3.25.76，@vee-validate/zod 适配器同代）；升 zod v4 属上游大版本迁移，
#   随 Vben 升级统一处理。暴露面：前端表单校验库，输入来自本院登录用户的表单页，非公开服务。
#
#   tar（曾有 18 条 high 公告，2026-12-03 起不再需要例外）：tar 只经
#   internal/vite-config > nitropack > @vercel/nft > @mapbox/node-pre-gyp 引入，而 nitropack 只用于
#   开发环境的 Nitro Mock（本仓库两个应用都设了 nitroMock: false）。上游把它列在生产依赖里，
#   `pnpm audit --prod` 一直在报，上游每发一条新公告 CI 就红一次。现在 nitropack 登记在
#   @vben/vite-config 的 devDependencies 里，生产依赖审计不再包含这条链；仓库里没有按生产模式
#   安装前端依赖的地方，开发和构建不受影响。以后若要把它放回生产依赖，须先让上游改用 tar >= 8.0.2。
ALLOWLIST: dict[str, tuple[str, str]] = {
    "GHSA-mrhx-c7xc-m3w5": (
        "Vben 上游 form-ui 锁 zod v3，升 v4 随上游大版本迁移；上线前清零",
        "",
    ),
}

GHSA_OF_URL = re.compile(r"/(GHSA-[a-z0-9-]+)$")


def main() -> int:
    proc = subprocess.run(
        ["pnpm", "audit", "--prod", "--audit-level", "high", "--json"],
        cwd=FRONTEND,
        capture_output=True,
        text=True,
    )
    # pnpm audit 有发现时退出码非 0；解析失败（如断网）也按失败处理，不静默放行
    try:
        report = json.loads(proc.stdout or "{}")
    except json.JSONDecodeError:
        print("pnpm audit 输出无法解析（stdout 前 500 字符）：")
        print((proc.stdout or "")[:500])
        print(proc.stderr[:500])
        return 1

    advisories = report.get("advisories") or {}
    failures: list[str] = []
    accepted: dict[str, list[str]] = {}
    for advisory in advisories.values():
        severity = str(advisory.get("severity", "")).lower()
        if severity not in BLOCKING_SEVERITIES:
            continue
        ghsa = GHSA_OF_URL.search(str(advisory.get("url", "")))
        key = ghsa.group(1) if ghsa else str(advisory.get("id"))
        line = (
            f"  [{severity}] {advisory.get('module_name')} "
            f"{advisory.get('vulnerable_versions')} → 修复版 {advisory.get('patched_versions')} "
            f"| {key} | {advisory.get('title')}"
        )
        if key not in ALLOWLIST:
            failures.append(line)
            continue
        reason, allowed_path = ALLOWLIST[key]
        paths = [
            path
            for finding in advisory.get("findings") or []
            for path in (finding.get("paths") or [])
        ]
        off_path = [p for p in paths if allowed_path and not p.startswith(allowed_path)]
        if off_path:
            failures.append(
                line + f"\n      已登记为例外，但出现了新的引入路径：{off_path[0]}"
            )
        else:
            accepted.setdefault(reason, []).append(line)

    accepted_count = sum(len(lines) for lines in accepted.values())
    if accepted:
        print(f"已接受的高危例外 {accepted_count} 条（上线前清零，见 ALLOWLIST）：")
        for reason, lines in accepted.items():
            print("\n".join(lines))
            print(f"      评估结论：{reason}")

    if failures:
        print(f"\n发现未接受的高危 / 严重漏洞 {len(failures)} 条，阻断合并（E01-T04）：")
        print("\n".join(failures))
        print("\n处理：优先升级补丁版；确实无法升级的按 ALLOWLIST 登记原因并另行评估。")
        return 1

    print("前端生产依赖高危 / 严重漏洞门禁通过（除已登记例外）。")
    return 0


if __name__ == "__main__":
    sys.exit(main())
