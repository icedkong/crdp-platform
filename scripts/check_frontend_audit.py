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
#   tar（high，16 条公告，2026-12-02 评估）：唯一的非开发依赖引入路径是
#   internal/vite-config > nitropack > @vercel/nft > @mapbox/node-pre-gyp > tar。nitropack 只用于
#   开发环境的 Nitro Mock（vite-config 里 nitroMock: !isBuild），@vercel/nft 用 node-pre-gyp 定位
#   原生模块的二进制路径，不调用其中的解压逻辑；tar 不进生产构建，构建过程也不解压外部归档。
#   这 16 条公告利用的都是解压或解析恶意归档，在本项目的用法里不可达。没有升级的原因：
#   上游 @mapbox/node-pre-gyp 2.x 把 tar 锁在 ^7.4.0，修复版都在 8.x（要求 Node >= 22，
#   且是 node-pre-gyp 未经验证的大版本）。已在 ^7 范围内升到 7.5.24（修掉 GHSA-ph3c-p786-j4rp）。
#   清零条件：@vercel/nft 的依赖链改用 tar >= 8.0.2，或 Vben 升级后 vite-config 不再依赖 nitropack。
TAR_GHSAS = (
    "GHSA-25mm-r35j-6hgm",
    "GHSA-3wwj-8j6r-q339",
    "GHSA-4pf9-5fpx-xmr6",
    "GHSA-6wwr-g865-f46r",
    "GHSA-72fp-85cc-g945",
    "GHSA-7c32-79xj-j3jp",
    "GHSA-98v3-7xjr-fg83",
    "GHSA-ffhw-4r4q-5cwv",
    "GHSA-gvrf-jx37-rjv5",
    "GHSA-hqgx-p3r3-2cfg",
    "GHSA-jmj2-9c5q-vw73",
    "GHSA-mhqm-9wj8-w7r4",
    "GHSA-mpg7-vg3p-wc3m",
    "GHSA-qv2w-fc3h-pm27",
    "GHSA-rgjp-p5j7-w36x",
    "GHSA-wpwg-r92p-fjjh",
)
TAR_BUILD_PATH = "internal__vite-config>nitropack>"
ALLOWLIST: dict[str, tuple[str, str]] = {
    "GHSA-mrhx-c7xc-m3w5": (
        "Vben 上游 form-ui 锁 zod v3，升 v4 随上游大版本迁移；上线前清零",
        "",
    ),
    **{
        ghsa: (
            "构建期依赖 nitropack > @vercel/nft > @mapbox/node-pre-gyp 引入，只用于开发环境 "
            "Nitro Mock，不进生产构建、不解压归档；上游把 tar 锁在 ^7.4.0，修复在 8.x。"
            "上游改用 tar >= 8.0.2 后删除（评估见文件头注释）",
            TAR_BUILD_PATH,
        )
        for ghsa in TAR_GHSAS
    },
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
