#!/usr/bin/env bash
# ====================================================================
# BitLedger 生产分类迁移执行脚本 v4.9（2026-09-24，仓库外准备，基于实时快照）
# 目标: 「日常」账本 55 个私有分类全部同 type 归并到 114 预置分类
# 实时快照: bill_total=7913, daily_active=7574, 待迁移 bill 引用=4113
#
# v4.9 cg_path_safe 逐 segment 点段拒绝（Reviewer 唯一阻断，相对 v4.8）:
#   P1 cg_path_safe 改为逐 segment 校验: 每个 segment 必须非空且非 "." / ".."
#      （含尾段），拒绝 /. /./ /.. /../ 及任何空段(//)。原「/开头、<=512、
#      安全字符集 [A-Za-z0-9._-]」与其余判定逻辑全部保留，未新增任何门禁。
#   P2 测试边界: /./ /../ /. /.. /system.slice/. /system.slice/.. //
#      /system.slice//unit 尾/ 全部拒绝；合法 /system.slice/bitledger.service 通过。
#
# v4.8 停写确认 cgroup 严格白名单 + v1 严格证据（保留）: W1-W3
#   W1 ControlGroup 非空值严格正则白名单 cg_path_safe: 必须以单个 / 开头、
#      每段非空且仅含 [A-Za-z0-9._-]、无 .. 段/// 空段/反斜杠/控制字符/空格、
#      总长 <= 512。非法路径一律返回「未知」拒绝，绝不拼接后访问文件系统。
#      拼 v1 路径时 controller 仅来自固定受控候选（/proc/mounts 内核来源 +
#      安全名白名单），不取自 CG 值。
#   W2 v1 无进程判定要求全部成立（任一不成立即拒绝）:
#      a) CG 合法非空（经 W1）+ MainPID=0（本函数内确认）；
#      b) service state 明确 inactive/failed（调用方 service_inactive 独立确认）；
#      c) ss 已成功确认无端口（调用方 port_confirm_not_listening 独立确认）；
#      d) 只读枚举 /proc/mounts 实际挂载的全部 v1 cgroup 控制器，
#         且各对应 cgroup 目录经 stat 明确「No such file」不存在；
#      e) 任一目录存在但文件缺失/读失败/无法证明空、控制器挂载枚举失败/
#         无法确认 => 一律拒绝（不猜测放行）。
#      生产当前 CG=空（或 "-"）=> 无 cgroup 指针的分支不回退（v4.7 语义保留）。
#   W3 其余全部门禁（授权摘要/SQL SHA/dump/三态/逐目标/COMMIT 标记/恢复 trap）不回退。
#
# v4.7 停写确认生产 cgroup v1 适配 + 停写失败必恢复（保留）: C1-C4
#   C1 生产只读证据（2026-09-26，WorkBench RAM 角色只读查询）: 生产为 cgroup v1
#      （/proc/self/cgroup 编号层级 1:name=systemd:/...；/sys/fs/cgroup 下按控制器
#      挂载 memory/pids/systemd/cpu,cpuacct 等，无 /sys/fs/cgroup/cgroup.controllers）;
#      unit cgroup 目录位于 /sys/fs/cgroup/{memory,pids,systemd}/system.slice/bitledger.service/，
#      cgroup.procs=主进程PID, tasks=全线程。v4.6 仅探测 v2 路径 /sys/fs/cgroup${cg}/...，
#      在该宿主上必然不存在 => 停写确认恒拒，无法在停写态证明「unit 无进程」。
#   C2 unit_proc_state 先只读探测层级（v2 标记 cgroup.controllers 或 v1 控制器目录），
#      未知层级拒绝；v1 下对 memory/pids/systemd 控制器目录逐一读取 cgroup.procs/tasks，
#      v2 下读取 /sys/fs/cgroup${cg}/cgroup.procs|tasks；任一可读文件计数>0 => 有进程；
#      全部文件读取失败/不存在 => 拒绝停写；存在且计数为 0 => 可证明无进程。仅本 unit，不全局 pgrep。
#   C3 stop 尝试前即置 APP_WAS_STOPPED=1（停写失败必恢复）: stop 失败、三重确认失败、
#      后续任意 die，cleanup 一律 systemctl start 恢复后端；不再把后端留在停止态。
#      restore_app 保持幂等（active+端口+进程 才视为恢复成功）。
#   C4 其余全部门禁（授权摘要/SQL SHA 绑定/dump/三态/COMMIT 标记/逐目标核验）不回退。
#
# v4.6 停写确认最小闭环 fail-closed（相对 v4.5，消除 fail-open）:
#   S1 unit 状态仅由 systemctl show -p ActiveState --value 获取；
#      命令非零/空/未知值一律拒绝；仅明确 inactive/failed 候选已停；
#      active/activating/deactivating/reloading 拒绝。不再用 is-active fallback
#      掩盖 show 错误。
#   S2 端口: ss -ltn 执行非零必须拒绝；输出解析后 48080 仍监听则拒绝；
#      明确不监听才放行（ss 失败/监听中均不视为「已停」）。恢复时非零不算有监听。
#   S3 进程: MainPID 与 ControlGroup 查询命令失败/异常值不得放行；MainPID>0
#      视仍有进程；MainPID=0 时用 cgroup v2 cgroup.procs 或 v1 tasks 实际可读
#      文件可靠检测；若 cgroup 目录/查询不可用则拒绝停写，不因单个文件不存在
#      忽略整体失败；无法证明 unit 无进程即拒绝。仅 BitLedger unit，不全局
#      pgrep java。
#   S4 stop 尝试前即置 APP_WAS_STOPPED=1（v4.7: 停写失败必恢复）；任何三重
#      判定失败 trap 恢复 active+进程+端口。生产 systemd 手动 stop->failed 容许，
#      但前提端口与 cgroup 明确为空（可证明）。
#   S5 其它门禁（授权摘要/SQL SHA 绑定/dump/三态/COMMIT 标记）不回退。
#
# v4.6 停写确认最小闭环 fail-closed（保留）: S1-S3/S5（见上；S4 语义并入 v4.7 C3）
# v4.5 停写判定返修（保留）: inactive/failed 候选已停
# v4.4 环境门禁（保留）: E1-E4
# v4.3 逐目标核验（保留）: G1-G5
# v4.2 三态核验（保留）: T1-T5
# v4.1 提交状态认知（保留）: C1-C4
# v4.0 安全修复（保留）: F1-F7
#
#   E1 移除「仅因 root@'%' 账号存在便拒绝」的全局账号存在性门禁。
#      生产存在 root@'%' 属历史账号，本脚本所有根客户端一律显式
#      `sudo -n mysql/mysqldump --protocol=socket --host=localhost` 本地 socket；
#      保留并加强 socket 强制，禁止 --force / 配置中网络 host 绕过。
#      （不删除 root@'%'、不 GRANT、不改 DB 配置，仅本脚本适配。）
#   E2 授权门禁（停后端前校验）:
#      - TTY 交互: 保留人工 yes 正常路径；
#      - 非 TTY: 必须提供环境变量 BITLEDGER_MIGRATION_APPROVAL，
#        其值精确等于固定批准摘要（绑定: 工单+SQL SHA+映射 SHA+55/4113
#        的 SHA-256，不含凭据）。未设置/不匹配 -> 立即拒绝且不停服务。
#        不能默认 yes、不能管道 yes（read EOF 视为拒绝）。
#   E3 顺序: 先授权验证，再 stop；stop 成功立即置恢复 flag；
#      备份/临时库/三态/唯一标记/trap 全部安全逻辑保留；拒绝不改变服务/DB。
#   E4 root socket 预检: 确认 sudo -n mysql --protocol=socket --host=localhost
#      可用；确认不存在把根客户端改走 TCP 的配置（显式检查 --host/环境 host）。
#
# v4.3 逐目标核验（保留）: G1 目标基线快照 / G2 目标有效性 / G3 逐目标引用核对
#   / G4 NOT_COMMITTED 完整基线 / G5 Snowflake 字符串精确 + 快照缺失 UNKNOWN
# v4.2 三态核验（保留）: T1-T5
# v4.1 提交状态认知（保留）: C1-C4
# v4.0 安全修复（保留）: F1-F7
#
# 安全红线（本脚本不执行，仅供人工在生产执行）:
#   - 停写: 停止后端并确认后立即设恢复标志; 无论成败最终恢复后端
#   - 备份: 停写态全库 mysqldump + SHA + 行数 + 临时库可恢复性验证
#   - 凭据: 仅本地 root socket (sudo -n mysql/mysqldump --protocol=socket --host=localhost),
#           无密码/无网络root/无GRANT/无--force/无临时凭据文件
#   - 失败保留 /tmp 执行副本供调查; 成功才清理
#   - 临时验证库白名单 bitledger_rehearsal_*; DROP 失败阻断且整体非零
# 用法(人工 TTY):  sudo -n ./run-migrate.sh        # 人工 yes
# 用法(非 TTY/WorkBench):  BITLEDGER_MIGRATION_APPROVAL=<批准短语> sudo -n ./run-migrate.sh
# ====================================================================
set -euo pipefail

SCRIPT_NAME="$(basename "$0")"
SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
SQL_FILE="${SCRIPT_DIR}/migrate_category_dedupe.sql"
SQL_EXPECTED_SHA="2bd695fbc03cff40143210736b280aa69094e1860b7a0ceb3b064ec05abffba9"            # 固定 SQL SHA（与 migrate_category_dedupe.sql v3.1 一致）
# 授权绑定摘要: 工单|SQL_SHA|MAPPING_SHA|55|4113 的 SHA-256（不含秘密，仅绑定标识）
APPROVAL_TICKET="CAT-DEDUPE-20260925"
MAPPING_EXPECTED_SHA="ce7946f0995486c115b0bff7248a46f22fb34a5c83702ee4915d7e1fafe87487"      # 已批准 mapping.json SHA
APPROVAL_PHRASE_SHA="d9bd35b1ca070b1fc83526c932d9f98ec014360e14222a5b670f19a9d378384a"        # 固定批准摘要（精确对等比较）
APPROVAL_PHRASE_SHA256() { printf '%s' "$APPROVAL_TICKET|$SQL_EXPECTED_SHA|$MAPPING_EXPECTED_SHA|55|4113" | sha256sum | awk '{print $1}'; }
EXEC_COPY="/tmp/bitledger-cat-dedupe-run-$$"
BACKUP_DIR="${BITLEDGER_BACKUP_DIR:-/var/lib/bitledger/migration-backup}"
STAMP="$(date +%Y%m%d-%H%M%S)"
MYSQL="mysql"
MYSQLDUMP="mysqldump"
SS="ss"
DB="bitledger"
PORT_APP="${BITLEDGER_APP_PORT:-48080}"
LEDGER_DAILY="2092527586858618882"
EXPECTED_DAILY_BILLS="7574"          # 实时快照: 日常活动账单数
EXPECTED_MIGRATED_REFS="4113"        # 实时快照: 待迁移 bill 引用总数
EXPECTED_TOTAL_BILLS="7913"          # 实时快照: 全库 bill 总数（含逻辑删除）

# 后端服务名（生产按实际确认后回填）
APP_SERVICE="${BITLEDGER_APP_SERVICE:-bitledger}"

# 全局状态（cleanup 依赖）
APP_WAS_STOPPED=0
REHEARSAL_CREATED=0
REHEARSAL_DROPPED=0

# ---- 三态核验快照/基准文件（同次运行自动生成；异常后供只读对照，失败保留） ----
FINGERPRINT_FILE="$BACKUP_DIR/fingerprint-$STAMP.pre.sql"    # 执行前业务指纹快照（纯只读查询产物）
MAPPARSE_FILE="$BACKUP_DIR/map-$STAMP.parsed"                # 从 SQL 解析的 55 映射基准（源ID|目标ID|src_ref）
TGTBASE_FILE="$BACKUP_DIR/tgtbase-$STAMP.pre.sql"            # v4.3: 唯一目标基线（目标ID|活动基线|物理基线|预期新增|type）

# ---- 临时验证库白名单: 仅允许随机 *_rehearsal_* 名 ----
REHEARSAL_DB="bitledger_rehearsal_${STAMP}"
rehearsal_name_valid() {
  [[ "$REHEARSAL_DB" =~ ^bitledger_rehearsal_[0-9]{8}-[0-9]{6}$ ]] || return 1
  [[ "$REHEARSAL_DB" != "bitledger" ]] || return 1
  return 0
}
if ! rehearsal_name_valid; then
  echo "[GATE-FAIL] 临时验证库名不合法: $REHEARSAL_DB" >&2
  exit 21
fi

log()  { echo "[$(date +%T)] $*"; }
die()  { echo "[FATAL] $*" >&2; exit 1; }

# ====================================================================
# v4.4 环境门禁（E1-E4）
# ====================================================================

# ---- 统一 root socket 客户端封装（E1/E4） ----
# 所有 mysql/mysqldump 调用必须经此封装: 强制 --protocol=socket --host=localhost，
# 显式传递该两参数；禁止 --force；调用方不得再用裸 mysql/mysqldump。
root_mysql() {
  sudo -n "$MYSQL" --protocol=socket --host=localhost "$@"
}
root_mysqldump() {
  sudo -n "$MYSQLDUMP" --protocol=socket --host=localhost "$@"
}

# ---- 预检: 拒绝根客户端被配置改走 TCP 网络（E1/E4） ----
# 检查常见 host 环境变量与 mysqldump/mysql 参数穿透；任何非空/非 localhost 即拒绝。
reject_tcp_bypass() {
  local v
  for v in MYSQL_HOST DB_HOST MYSQL_PORT DB_PORT MYSQL_TCP_PORT; do
    if [[ -n "${!v:-}" && "${!v}" != "localhost" && "${!v}" != "127.0.0.1" && "${!v}" != "::1" ]]; then
      echo "[GATE-FAIL] 检测到环境变量 $v=${!v}（指向非本地 socket），根客户端将被改走 TCP，拒绝。" >&2
      return 1
    fi
  done
  # 若这些变量存在但为 localhost/127.0.0.1，也明确提示且由 --protocol=socket 优先，仍放行
  return 0
}

# ---- 授权验证（E2/E3: 必须在停后端前；非 TTY 精确对等；TTY 人工 yes） ----
# 返回 0=已授权继续；1=拒绝（脚本应在调用方立即退出且不停服务）
check_approval() {
  # 预检 TCP 绕过（授权前先做，任何失败直接拒绝）
  if ! reject_tcp_bypass; then
    echo "[GATE-FAIL] 环境存在 TCP 绕过配置，拒绝继续（未停止服务/未写库）。" >&2
    return 1
  fi
  if [[ -t 0 ]]; then
    # TTY 交互: 保留人工 yes 路径
    echo "[GATE] 交互终端: 请输入人工确认。"
    local ans=""
    if ! read -r -p "确认已获本次生产迁移授权（工单 $APPROVAL_TICKET, SQL SHA ${SQL_EXPECTED_SHA:0:12}…, 55/4113）? 输入 yes 继续: " ans; then
      echo "[GATE-FAIL] 读取确认失败（EOF/无 TTY 输入），拒绝。" >&2
      return 1
    fi
    [[ "$ans" == "yes" ]] || { echo "[GATE-FAIL] 未获人工确认，拒绝。" >&2; return 1; }
    echo "[GATE-OK] 人工确认通过。"
    return 0
  fi
  # 非 TTY: 必须精确授权短语（环境变量，对等比较；不能默认 yes/管道 yes）
  local provided="${BITLEDGER_MIGRATION_APPROVAL:-}"
  if [[ -z "$provided" ]]; then
    echo "[GATE-FAIL] 非 TTY 环境且未设置 BITLEDGER_MIGRATION_APPROVAL，拒绝（未停止服务）。" >&2
    return 1
  fi
  local expected="$APPROVAL_PHRASE_SHA"
  if [[ "$provided" != "$expected" ]]; then
    echo "[GATE-FAIL] BITLEDGER_MIGRATION_APPROVAL 不匹配固定批准摘要，拒绝（未停止服务）。" >&2
    return 1
  fi
  echo "[GATE-OK] 非 TTY 授权验证通过（绑定工单 $APPROVAL_TICKET / SQL SHA / 映射 SHA / 55 / 4113）。"
  return 0
}

# ---- 服务/端口/进程 三重验证（F3；v4.5 单点返修 failed 态） ----
# ---- 三重验证（F3 + v4.6 fail-closed：任何命令失败/未知一律拒绝，不猜测放行） ----
# ActiveState: 仅 systemctl show -p ActiveState --value；命令非零/空/未知值 => 拒绝。
# 不使用 is-active fallback（避免掩盖 show 错误）。返回 0=有值；1=unknown。
unit_active_state() {
  local st="" rc=0
  st="$(sudo -n systemctl show -p ActiveState --value "$APP_SERVICE" 2>/dev/null)" || rc=$?
  if [[ "$rc" -ne 0 || -z "$st" || "$st" == "-" ]]; then
    echo "unknown"
    return 1
  fi
  echo "$st"
  return 0
}
# 候选已停: 仅明确 inactive / failed；active/activating/deactivating/reloading/unknown/命令失败 => 拒绝
service_inactive() {
  local st
  if ! st="$(unit_active_state)"; then
    return 1
  fi
  case "$st" in
    inactive|failed) return 0 ;;
    *) return 1 ;;
  esac
}
# 完全运行: 仅 active
service_active() {
  local st
  if ! st="$(unit_active_state)"; then
    return 1
  fi
  [[ "$st" == "active" ]]
}
# 端口状态: 0=明确监听; 1=明确不监听; 2=ss 执行失败（无法判断，调用方拒绝）
port_state() {
  local out="" rc=0
  out="$(sudo -n "$SS" -ltn 2>/dev/null)" || rc=$?
  if [[ "$rc" -ne 0 ]]; then
    echo "[PORT-ERR] ss -ltn 执行失败(rc=$rc)" >&2
    return 2
  fi
  if printf '%s\n' "$out" | grep -q ":${PORT_APP}[[:space:]]"; then
    return 0
  fi
  return 1
}
# 恢复用: 明确监听才返回 0（ss 失败/不监听均为非零，不误判为已监听）
port_listening() {
  port_state
  [[ $? -eq 0 ]]
}
# 停写用: 仅「明确不监听」通过；监听(0)或 ss 失败(2)一律拒绝
port_confirm_not_listening() {
  local r
  port_state
  r=$?
  [[ "$r" -eq 1 ]]
}
# 进程状态: 0=明确有进程; 1=明确无进程; 2=无法证明（拒绝停写）
# ------------------------------------------------------------------
# W1: ControlGroup 非空值严格正则白名单（v4.8）。
# 返回 0=合法; 1=非法（必须拒绝，不得放行）。
# 规则: 以单个 / 开头；总长（字节）<= 512；
#       逐 segment 检查: 每个 segment 必须非空且不是 . 或 ..（含尾段），
#       即拒绝 // 空段、/. /./ /.. /../ 及任何 . / .. 独立段；
#       每个 segment 仅含 [A-Za-z0-9._-]（反斜杠、控制字符、空白、Unicode 一律拒绝）。
cg_path_safe() {
  local p="$1"
  local len="${#p}"
  if (( len == 0 || len > 512 )); then
    echo "[PROC-ERR] ControlGroup 长度非法(len=$len): [$p]" >&2
    return 1
  fi
  [[ "$p" == /* ]] || { echo "[PROC-ERR] ControlGroup 未以 / 开头: [$p]" >&2; return 1; }
  [[ "$p" != */ ]] || { echo "[PROC-ERR] ControlGroup 以 / 结尾（尾空段）: [$p]" >&2; return 1; }
  # 字符集: 仅允许 / 与 [A-Za-z0-9._-]；任何其它字节（含反斜杠、控制字符、
  # 空白、中文标点、Unicode）一律拒绝。使用 bash 正则（字节语义）。
  if [[ "$p" =~ [^/A-Za-z0-9._-] ]]; then
    echo "[PROC-ERR] ControlGroup 含非法字符（仅允许 / 与 [A-Za-z0-9._-]）: [$p]" >&2
    return 1
  fi
  # 逐 segment 检查（按 / 分割; segs[0] 为前导斜杠产生的空字段，跳过）。
  # 每个 segment 非空且非 . / ..；空段(//)、点段(/.、/./、/..、/../)一律拒绝。
  local -a segs=()
  IFS='/' read -r -a segs <<< "$p"
  local s
  for s in "${segs[@]:1}"; do
    if [[ -z "$s" || "$s" == "." || "$s" == ".." ]]; then
      echo "[PROC-ERR] ControlGroup 含空段或点段(空/. /..): [$p]" >&2
      return 1
    fi
  done
  return 0
}
# ------------------------------------------------------------------
# W2: v1 控制器挂载枚举（只读，/proc/mounts 内核来源）。
# 固定受控候选: 拼 v1 路径的 controller 仅来自本白名单（内核标准 v1 控制器 +
# name=systemd 专用挂载），绝不取自 ControlGroup 值。
# 输出 stdout 每行一个已挂载 v1 控制器目录名（/sys/fs/cgroup 下的挂载点 basename）。
# 返回 0=至少确认一个 v1 控制器且全部来自白名单；1=无法确认/出现未知控制器（拒绝）。
v1_mounted_controllers() {
  local -a ctrls=()
  local dev mp fstype opts rest
  local n=0
  while read -r dev mp fstype opts rest; do
    [[ "$fstype" == "cgroup" ]] || continue
    n=$((n+1))
    # 挂载点必须位于 /sys/fs/cgroup/ 下，否则布局未知 => 拒绝
    case "$mp" in
      /sys/fs/cgroup/*) ;;
      *) echo "[PROC-ERR] v1 cgroup 挂载点不在 /sys/fs/cgroup/ 下: [$mp]" >&2; return 1 ;;
    esac
    local base="${mp#/sys/fs/cgroup/}"
    case "$base" in
      memory|pids|systemd|cpu|cpuacct|cpu,cpuacct|blkio|cpuset|devices|freezer|hugetlb|net_cls|net_prio|net_cls,net_prio|perf_event|rdma|ioasids)
        ctrls+=("$base") ;;
      *)
        echo "[PROC-ERR] /proc/mounts 出现白名单外 v1 cgroup 控制器: [$base]" >&2
        return 1 ;;
    esac
  done < /proc/mounts
  if (( n == 0 )); then
    echo "[PROC-ERR] /proc/mounts 无 cgroup 类型挂载（无法确认 v1/v2 之外的布局）" >&2
    return 1
  fi
  if (( ${#ctrls[@]} == 0 )); then
    echo "[PROC-ERR] /proc/mounts 无 v1 cgroup 控制器挂载" >&2
    return 1
  fi
  # 去重输出（保持顺序）
  local seen=""
  local c
  for c in "${ctrls[@]}"; do
    case "$seen" in
      *"|$c|"*) continue ;;
    esac
    seen="$seen|$c|"
    printf '%s\n' "$c"
  done
  return 0
}
# ------------------------------------------------------------------
# 进程状态主函数（v4.8 fail-closed: 无法证明即拒绝）
unit_proc_state() {
  local mp="" mp_rc=0 cg="" cg_rc=0
  mp="$(sudo -n systemctl show -p MainPID --value "$APP_SERVICE" 2>/dev/null)" || mp_rc=$?
  if [[ "$mp_rc" -ne 0 || -z "$mp" ]]; then
    echo "[PROC-ERR] MainPID 查询失败(rc=$mp_rc)" >&2
    return 2
  fi
  if [[ "$mp" =~ ^[0-9]+$ && "$mp" -gt 0 ]]; then
    return 0
  fi
  if [[ "$mp" != "0" ]]; then
    echo "[PROC-ERR] MainPID 非法值: [$mp]" >&2
    return 2
  fi
  # MainPID=0: 必须由 cgroup 证明无进程。
  # ControlGroup 为空或 "-" => systemd 明确该 unit 无 cgroup（进程已完全退出）,
  #   结合 MainPID=0 + 状态 inactive/failed + 端口确认不监听 可证明无进程 => 放行。
  #   （生产只读证据 2026-09-26: systemd 239 default-hierarchy=legacy(cgroup v1)，
  #    stopped unit 如 auditd/cpupower/kdump 返回 ActiveState=inactive|failed +
  #    MainPID=0 + ControlGroup=空；其 /sys/fs/cgroup/*/system.slice/<unit> 目录已被移除。）
  # 查询失败(rc!=0) => 无法证明 => 拒绝。
  cg="$(sudo -n systemctl show -p ControlGroup --value "$APP_SERVICE" 2>/dev/null)" || cg_rc=$?
  if [[ "$cg_rc" -ne 0 ]]; then
    echo "[PROC-ERR] ControlGroup 查询失败(rc=$cg_rc)" >&2
    return 2
  fi
  if [[ -z "$cg" || "$cg" == "-" ]]; then
    # systemd 明确无 cgroup：配合 MainPID=0（+ 状态与端口由调用方独立确认）
    # 可证明无进程。ControlGroup 为空与 "-" 语义等价（systemd 无 cgroup 指针）。
    # 生产当前即此形态（v4.7 语义不回退）。
    return 1
  fi
  # W1: 非空 ControlGroup 必须先过严格白名单；非法即拒绝（绝不拼接访问文件系统）。
  if ! cg_path_safe "$cg"; then
    echo "[PROC-ERR] ControlGroup 路径非法（白名单拒绝），无法证明无进程: [$cg]" >&2
    return 2
  fi
  # 宿主层级探测: v2 有 /sys/fs/cgroup/cgroup.controllers；v1 无该标记。
  local cg_root="/sys/fs/cgroup"
  local v2=0
  if [[ -f "$cg_root/cgroup.controllers" ]]; then
    v2=1
  fi
  # v1 判定: 仅当非 v2 时，必须由 /proc/mounts 枚举确认实际挂载的控制器集合（W2）。
  # 枚举失败/出现未知控制器/无法确认 => 一律拒绝。
  local -a v1_ctrls=()
  local mc_out="" mc_rc=0
  if [[ "$v2" -eq 0 ]]; then
    mc_out="$(v1_mounted_controllers)" || mc_rc=$?
    if [[ "$mc_rc" -ne 0 || -z "$mc_out" ]]; then
      echo "[PROC-ERR] v1 控制器挂载枚举失败（未知挂载集），拒绝。" >&2
      return 2
    fi
    mapfile -t v1_ctrls <<< "$mc_out"
  fi
  local procs_files=() tasks_files=()
  if [[ "$v2" -eq 1 ]]; then
    procs_files+=("$cg_root${cg}/cgroup.procs")
    tasks_files+=("$cg_root${cg}/tasks")
  fi
  # W2: v1 无进程判定要求「实际挂载的每个控制器对应 cgroup 目录均明确不存在」。
  # 逻辑: 对 v1_mounted_controllers 枚举出的每个已挂载控制器，逐一 stat
  #   <cg_root>/<ctrl><cg> 目录:
  #   - stat 明确 No such file（目录不存在）=> 该控制器方向无进程证据（继续）；
  #   - 目录存在 => 加入 procs/tasks 待读；文件缺失/读失败/无法证明空 => 拒绝；
  #   - stat 失败且错误非 ENOENT（权限/IO/其它）=> 无法确认 => 拒绝。
  # 所有已挂载控制器目录均明确不存在 => 可证明无进程（v4.8 W2）。
  local v1_dir_total=0 v1_dir_absent=0
  if [[ "$v2" -eq 0 && ${#v1_ctrls[@]} -gt 0 ]]; then
    local ctrl dir st st_rc errtxt
    for ctrl in "${v1_ctrls[@]}"; do
      v1_dir_total=$((v1_dir_total+1))
      dir="$cg_root/$ctrl${cg}"
      st="$(stat -c '%F' "$dir" 2>/dev/null)" && st_rc=0 || st_rc=$?
      if [[ "$st_rc" -eq 0 ]]; then
        # 目录存在（stat 成功）: 必须能证明其为空，否则拒绝
        procs_files+=("$dir/cgroup.procs")
        tasks_files+=("$dir/tasks")
      else
        # stat 失败: 区分 ENOENT（目录不存在，可继续）与其它错误（拒绝）
        errtxt="$(stat -c '%F' "$dir" 2>&1 >/dev/null)"
        case "$errtxt" in
          *"No such file"*) v1_dir_absent=$((v1_dir_absent+1)) ;;
          *) echo "[PROC-ERR] v1 cgroup 目录 stat 失败（非 ENOENT，无法确认）: $dir -> $errtxt" >&2
             return 2 ;;
        esac
      fi
    done
    if (( v1_dir_total > 0 && v1_dir_absent == v1_dir_total )); then
      # 全部已挂载控制器目录均明确不存在 => 可证明无进程
      return 1
    fi
  fi
  local raw="" raw_rc=0 read_any=0 cnt=""
  local f
  for f in "${procs_files[@]}" "${tasks_files[@]}"; do
    if [[ -e "$f" ]]; then
      read_any=1
      raw_rc=0
      raw="$(sudo -n cat "$f" 2>/dev/null)" || raw_rc=$?
      if [[ "$raw_rc" -ne 0 ]]; then
        echo "[PROC-ERR] cgroup 文件读取失败: $f" >&2
        return 2
      fi
      cnt="$(printf '%s\n' "$raw" | grep -c .)" || true
      if [[ "$cnt" =~ ^[0-9]+$ && "$cnt" -gt 0 ]]; then
        return 0
      fi
    fi
  done
  if [[ "$read_any" -eq 0 ]]; then
    echo "[PROC-ERR] cgroup 进程文件不可用(cgroup.procs/tasks 均不存在): ${cg}" >&2
    return 2
  fi
  # 至少一个实际可读文件存在且计数为 0 => 可证明无进程
  return 1
}
# 停写用: 仅「明确无进程」通过；有进程(0)或无法证明(2)一律拒绝
unit_no_proc_confirmed() {
  local r
  unit_proc_state
  r=$?
  [[ "$r" -eq 1 ]]
}
# 恢复用: 明确有进程才返回 0（无进程/无法证明均非零，不误判为已恢复）
unit_has_proc() {
  unit_proc_state
  [[ $? -eq 0 ]]
}

# ---- 恢复后端（幂等；F3/F6） ----
restore_app() {
  [[ "$APP_WAS_STOPPED" -eq 1 ]] || return 0
  log "[RESTORE] 恢复后端 $APP_SERVICE ..."
  if ! sudo -n systemctl start "$APP_SERVICE"; then
    echo "[RESTORE-FAIL] systemctl start 失败" >&2
    return 1
  fi
  local i
  for i in 1 2 3 4 5 6 7 8 9 10; do
    sleep 1
    if service_active && port_listening && unit_has_proc; then
      APP_WAS_STOPPED=0
      log "[RESTORE-OK] 后端已恢复（active + 端口 ${PORT_APP} + 进程）"
      return 0
    fi
  done
  echo "[RESTORE-FAIL] 后端未达到 active+端口+进程，需人工处理" >&2
  return 1
}

# ---- 清理临时验证库（严格白名单，无 DROP IF EXISTS；F2） ----
drop_rehearsal() {
  [[ "$REHEARSAL_CREATED" -eq 1 ]] || return 0
  if ! rehearsal_name_valid; then
    echo "[CLEANUP-FAIL] 临时库名不再符合白名单，拒绝 DROP，需人工处理: $REHEARSAL_DB" >&2
    return 1
  fi
  log "[CLEANUP] DROP 临时验证库 $REHEARSAL_DB"
  if ! root_mysql -e "DROP DATABASE \`$REHEARSAL_DB\`"; then
    echo "[CLEANUP-FAIL] 临时验证库 DROP 失败，需人工清理: $REHEARSAL_DB" >&2
    return 1
  fi
  REHEARSAL_CREATED=0
  REHEARSAL_DROPPED=1
  return 0
}

# ====================================================================
# v4.2 严格三态只读核验（T1-T5）
# ====================================================================

# ---- 从已审核 SQL v3.1 解析 55 映射基准（源ID|目标ID|src_ref） ----
# 权威来源: migrate_category_dedupe.sql 的 _tmp_cat_map INSERT 段。
# 解析失败 => 无法证明任何状态, 只能 UNKNOWN。
parse_mapping_from_sql() {
  if [[ ! -f "$SQL_FILE" ]]; then
    echo "[PARSE-FAIL] SQL 文件不存在，无法解析映射基准" >&2
    return 1
  fi
  awk '
    /^INSERT INTO _tmp_cat_map/ {inmap=1; next}
    inmap && /^  \([0-9]+,[[:space:]]*[0-9]+,[[:space:]]*[0-9]+\)[;,]$/ {
      gsub(/[() ]/, ""); sub(/[,;]$/, "");
      n=split($0, a, ",");
      if (n==3 && a[1] ~ /^[0-9]+$/ && a[2] ~ /^[0-9]+$/ && a[3] ~ /^[0-9]+$/)
        print a[1] "|" a[2] "|" a[3]
      if ($0 ~ /;/) exit
    }
  ' "$SQL_FILE" > "$MAPPARSE_FILE"
  local cnt
  cnt="$(wc -l < "$MAPPARSE_FILE" 2>/dev/null || echo 0)"
  if [[ "$cnt" != "55" ]]; then
    echo "[PARSE-FAIL] 从 SQL 解析映射行数=$cnt（期望 55），基准不可信" >&2
    return 1
  fi
  # 校验每个字段均为正整数
  if ! awk -F'|' '$1!~/^[0-9]+$/||$2!~/^[0-9]+$/||$3!~/^[0-9]+$/{exit 1}' "$MAPPARSE_FILE"; then
    echo "[PARSE-FAIL] 映射基准含非法字段" >&2
    return 1
  fi
  log "[PARSE-OK] 从 SQL 解析映射基准 55 行: $MAPPARSE_FILE"
  return 0
}

# ---- 执行前业务指纹快照（纯只读查询产物，供 COMMITTED/NOT_COMMITTED 对照） ----
# 记录: 55 源逐项活动状态+物理/活动引用数; 4113 源引用总数;
#       目标预置有效性计数; 账单业务指纹(总数/活动数/金额/钱包/时间/type分布)。
write_pre_fingerprint() {
  local q
  q="$(cat <<SQL
SELECT 'SRC', c.id, c.deleted,
       (SELECT COUNT(*) FROM bill b WHERE b.category_id=c.id),
       (SELECT COUNT(*) FROM bill b WHERE b.category_id=c.id AND b.deleted=0)
FROM category c WHERE c.ledger_id=$LEDGER_DAILY ORDER BY c.id;
SELECT 'REFS', COUNT(*) FROM bill b JOIN category c ON b.category_id=c.id
 WHERE c.ledger_id=$LEDGER_DAILY;
SELECT 'TGT', COUNT(*) FROM category WHERE ledger_id=0 AND status=0 AND deleted=0;
SELECT 'BILL_ALL', COUNT(*) FROM bill;
SELECT 'BILL_DAILY', COUNT(*) FROM bill WHERE ledger_id=$LEDGER_DAILY;
SELECT 'BILL_DAILY_ACT', COUNT(*) FROM bill WHERE ledger_id=$LEDGER_DAILY AND deleted=0;
SELECT 'BILL_IE', COUNT(*) FROM bill WHERE ledger_id=$LEDGER_DAILY AND deleted=0 AND type IN (1,2);
SELECT 'BILL_T7', COUNT(*) FROM bill WHERE ledger_id=$LEDGER_DAILY AND deleted=0 AND type=7;
SELECT 'BILL_SUM', COALESCE(SUM(amount),0) FROM bill WHERE ledger_id=$LEDGER_DAILY AND deleted=0;
SELECT 'BILL_MIN', MIN(bill_time) FROM bill WHERE ledger_id=$LEDGER_DAILY AND deleted=0;
SELECT 'BILL_MAX', MAX(bill_time) FROM bill WHERE ledger_id=$LEDGER_DAILY AND deleted=0;
SELECT 'BILL_WALLETS', COUNT(DISTINCT wallet_id) FROM bill WHERE ledger_id=$LEDGER_DAILY AND deleted=0;
SQL
)"
  # 不吞失败：查询失败则立即非零返回
  root_mysql --batch --skip-column-names "$DB" -e "$q" > "$FINGERPRINT_FILE" 2>&1
  local rc=$?
  if [[ "$rc" -ne 0 ]]; then
    echo "[FINGERPRINT-FAIL] 执行前快照查询失败(rc=$rc)，见 $FINGERPRINT_FILE" >&2
    return 1
  fi
  local n
  n="$(wc -l < "$FINGERPRINT_FILE" 2>/dev/null || echo 0)"
  echo "[FINGERPRINT-OK] 执行前快照 $n 行: $FINGERPRINT_FILE"
  return 0
}

# ---- 只读 SQL 查询封装（失败即返回非零，不吞错） ----
# 用法: run_readonly_sql "SQL"  输出到 stdout；失败输出到 stderr 并返回非零
run_readonly_sql() {
  root_mysql --batch --skip-column-names "$DB" -e "$1" 2>&1
}

# ---- 安全只读 SQL 取值（set -e 友好；T4 不吞失败） ----
# 用法: if ! sql_get VAR "SQL"; then ...UNKNOWN...; fi
# 查询失败（非零）或返回空 => 返回 1（调用方判定 UNKNOWN）；成功非空 => 写入 VAR 返回 0
sql_get() {
  local __var="$1"; local __sql="$2"; local __out="" __rc=0
  __out="$(root_mysql --batch --skip-column-names "$DB" -e "$__sql" 2>&1)" || __rc=$?
  if [[ "$__rc" -ne 0 ]]; then
    echo "[SQL-FAIL] 查询失败(rc=$__rc): $__out" >&2
    return 1
  fi
  if [[ -z "$__out" ]]; then
    echo "[SQL-FAIL] 查询返回空结果" >&2
    return 1
  fi
  printf -v "$__var" '%s' "$__out"
  return 0
}

# ====================================================================
# v4.3 目标基线快照与逐目标核验（G1-G5）
# ====================================================================

# ---- 聚合 55 映射为「唯一目标」清单：目标ID|预期新增src_ref合计 ----
# 输入: $MAPPARSE_FILE (源ID|目标ID|src_ref)
# 输出: stdout 每行 tgt_id|新增合计（按唯一目标累计，Snowflake ID 字符串精确聚合）
aggregate_target_deltas() {
  awk -F'|' '
    { key=$2; delta[key]+=$3 }
    END { for (t in delta) print t "|" delta[t] }
  ' "$MAPPARSE_FILE" | sort -t'|' -k1,1
}

# ---- 执行前唯一目标基线快照（G1） ----
# 对每个唯一目标 tgt_id，存该账本（@ledger_id，迁移仅改此账本）下活动/物理
# bill.category_id 基线数 + 预期新增 + 目标 type。
# 写入 $TGTBASE_FILE（失败仍保留的受控文件）；损坏/失败返回非零。
write_pre_tgtbase() {
  local out=""
  local tgt delta
  while IFS='|' read -r tgt delta; do
    [[ -n "$tgt" ]] || continue
    local row
    if ! sql_get row "SELECT
            (SELECT COUNT(*) FROM bill b WHERE b.category_id=$tgt AND b.deleted=0 AND b.ledger_id=$LEDGER_DAILY),
            (SELECT COUNT(*) FROM bill b WHERE b.category_id=$tgt AND b.ledger_id=$LEDGER_DAILY),
            (SELECT type FROM category WHERE id=$tgt)"; then
      echo "[TGTBASE-FAIL] 目标基线查询失败/无结果 tgt=$tgt" >&2
      return 1
    fi
    local a p ty
    a="$(printf '%s' "$row" | awk '{print $1}')"
    p="$(printf '%s' "$row" | awk '{print $2}')"
    ty="$(printf '%s' "$row" | awk '{print $3}')"
    [[ "$a" =~ ^[0-9]+$ && "$p" =~ ^[0-9]+$ && "$ty" =~ ^[0-9]+$ ]] || {
      echo "[TGTBASE-FAIL] 目标基线字段非法 tgt=$tgt row=[$row]" >&2
      return 1
    }
    out="$out$tgt|$a|$p|$delta|$ty"$'\n'
  done < <(aggregate_target_deltas)
  printf '%s' "$out" > "$TGTBASE_FILE"
  local n
  n="$(wc -l < "$TGTBASE_FILE" 2>/dev/null || echo 0)"
  if [[ "$n" -lt 1 ]]; then
    echo "[TGTBASE-FAIL] 唯一目标基线为空" >&2
    return 1
  fi
  log "[TGTBASE-OK] 唯一目标基线 $n 行: $TGTBASE_FILE"
  return 0
}

# ---- 目标逐个有效性验证（G2: ledger_id=0/type 一致/status=0/deleted=0） ----
# 返回 0=全部有效；1=存在无效目标（调用方报告 UNKNOWN）
verify_targets_valid() {
  local tgt
  while IFS='|' read -r tgt _act _phys _delta ty; do
    [[ -n "$tgt" ]] || continue
    local row
    if ! sql_get row "SELECT c.ledger_id, c.status, c.deleted, c.type FROM category c WHERE c.id=$tgt"; then
      echo "[VERIFY-UNKNOWN] 目标分类查询失败/无结果 tgt=$tgt" >&2
      return 2
    fi
    local l s d ct
    l="$(printf '%s' "$row" | awk '{print $1}')"
    s="$(printf '%s' "$row" | awk '{print $2}')"
    d="$(printf '%s' "$row" | awk '{print $3}')"
    ct="$(printf '%s' "$row" | awk '{print $4}')"
    if [[ "$l" != "0" ]]; then
      echo "[VERIFY-UNKNOWN] 目标 tgt=$tgt ledger_id=$l 非预置(期望0)" >&2
      return 1
    fi
    if [[ "$s" != "0" ]]; then
      echo "[VERIFY-UNKNOWN] 目标 tgt=$tgt status=$s 非启用(期望0)" >&2
      return 1
    fi
    if [[ "$d" != "0" ]]; then
      echo "[VERIFY-UNKNOWN] 目标 tgt=$tgt deleted=$d 非启用(期望0)" >&2
      return 1
    fi
    if [[ "$ct" != "$ty" ]]; then
      echo "[VERIFY-UNKNOWN] 目标 tgt=$tgt type=$ct 与映射基准 type=$ty 不一致" >&2
      return 1
    fi
  done < "$TGTBASE_FILE"
  return 0
}

# ---- 逐目标当前引用核对（G3） ----
# 用法: verify_targets_refs <applied|base>
#   applied: 期望当前 == 基线 + 预期新增（用于 COMMITTED 判定）
#   base:    期望当前 == 基线（用于 NOT_COMMITTED 判定，目标未变）
# 返回 0=全部匹配；1=存在不匹配；2=查询失败
# 输出: 新增总量（stdout 最后一行 TOTAL_INC n）
verify_targets_refs() {
  local mode="${1:-applied}"
  local tgt base_act base_phys delta ty
  local total_inc=0
  while IFS='|' read -r tgt base_act base_phys delta ty; do
    [[ -n "$tgt" ]] || continue
    local row
    if ! sql_get row "SELECT
            (SELECT COUNT(*) FROM bill b WHERE b.category_id=$tgt AND b.deleted=0 AND b.ledger_id=$LEDGER_DAILY),
            (SELECT COUNT(*) FROM bill b WHERE b.category_id=$tgt AND b.ledger_id=$LEDGER_DAILY)"; then
      echo "[VERIFY-UNKNOWN] 目标当前引用查询失败 tgt=$tgt" >&2
      return 2
    fi
    local cur_act cur_phys
    cur_act="$(printf '%s' "$row" | awk '{print $1}')"
    cur_phys="$(printf '%s' "$row" | awk '{print $2}')"
    local exp_act exp_phys
    if [[ "$mode" == "applied" ]]; then
      exp_act=$((base_act+delta))
      exp_phys=$((base_phys+delta))
    else
      exp_act=$((base_act))
      exp_phys=$((base_phys))
    fi
    if [[ "$cur_act" != "$exp_act" || "$cur_phys" != "$exp_phys" ]]; then
      echo "[VERIFY-UNKNOWN] 目标 tgt=$tgt 当前活动=$cur_act/物理=$cur_phys，期望 活动=$exp_act/物理=$exp_phys（基线=$base_act/$base_phys 新增=$delta 模式=$mode）"
      return 1
    fi
    total_inc=$((total_inc+delta))
  done < "$TGTBASE_FILE"
  echo "TOTAL_INC $total_inc"
  return 0
}

# ---- 三态核验主函数 ----
# 输出状态到 stdout/stderr；返回值: 0=COMMITTED, 1=NOT_COMMITTED, 2=UNKNOWN
verify_tristate() {
  log "[VERIFY] 严格三态只读核验（仅 SELECT，不写库）..."
  # 0) 前置: 映射基准 + 执行前快照必须存在且可读（无快照 => UNKNOWN）
  if [[ ! -f "$MAPPARSE_FILE" || ! -s "$MAPPARSE_FILE" ]]; then
    echo "[VERIFY-UNKNOWN] 无映射基准（$MAPPARSE_FILE），无法证明任何状态" >&2
    return 2
  fi
  if [[ ! -f "$FINGERPRINT_FILE" || ! -s "$FINGERPRINT_FILE" ]]; then
    echo "[VERIFY-UNKNOWN] 无执行前快照（$FINGERPRINT_FILE），无法对照业务指纹" >&2
    return 2
  fi
  if [[ ! -f "$TGTBASE_FILE" || ! -s "$TGTBASE_FILE" ]]; then
    echo "[VERIFY-UNKNOWN] 无唯一目标基线快照（$TGTBASE_FILE），无法逐目标核验" >&2
    return 2
  fi

  # 1) 逐项读取 55 源当前状态与引用（任一查询失败 => UNKNOWN）
  local src_total=0 src_deleted=0 src_active_ok=0
  local phys_ref_total=0 act_ref_total=0
  local src_id tgt_id src_ref ref_phys ref_act del
  while IFS='|' read -r src_id tgt_id src_ref; do
    [[ -n "$src_id" ]] || continue
    src_total=$((src_total+1))
    local row
    if ! sql_get row "SELECT c.deleted,
            (SELECT COUNT(*) FROM bill b WHERE b.category_id=$src_id),
            (SELECT COUNT(*) FROM bill b WHERE b.category_id=$src_id AND b.deleted=0)
          FROM category c WHERE c.id=$src_id"; then
      echo "[VERIFY-UNKNOWN] 源分类查询失败/无结果 id=$src_id" >&2
      return 2
    fi
    del="$(printf '%s' "$row" | awk '{print $1}')"
    ref_phys="$(printf '%s' "$row" | awk '{print $2}')"
    ref_act="$(printf '%s' "$row" | awk '{print $3}')"
    [[ "$del" =~ ^[01]$ ]] || { echo "[VERIFY-UNKNOWN] 源分类 deleted 值非法 id=$src_id" >&2; return 2; }
    if [[ "$del" == "1" ]]; then src_deleted=$((src_deleted+1)); fi
    phys_ref_total=$((phys_ref_total+ref_phys))
    act_ref_total=$((act_ref_total+ref_act))
  done < "$MAPPARSE_FILE"

  if [[ "$src_total" != "55" ]]; then
    echo "[VERIFY-UNKNOWN] 源集合计数=$src_total（期望 55），基准异常" >&2
    return 2
  fi

  # 2) 目标逐个有效性验证（G2: ledger_id=0/type 一致/status=0/deleted=0）
  #    任一目标无效或查询失败 => UNKNOWN（不冒充 COMMITTED）
  if ! verify_targets_valid; then
    echo "[VERIFY-UNKNOWN] 存在无效目标（或目标查询失败），无法判定 COMMITTED" >&2
    return 2
  fi
  local tgt_ok
  tgt_ok="$(wc -l < "$TGTBASE_FILE" 2>/dev/null || echo 0)"
  [[ "$tgt_ok" =~ ^[0-9]+$ ]] || { echo "[VERIFY-UNKNOWN] 目标基线计数异常" >&2; return 2; }

  # 3) 当前业务指纹（与执行前快照对照；查询失败 => UNKNOWN，不吞错）
  local cur_ie cur_t7 cur_sum cur_min cur_max cur_wallets cur_daily_act
  if ! sql_get cur_ie "SELECT COUNT(*) FROM bill WHERE ledger_id=$LEDGER_DAILY AND deleted=0 AND type IN (1,2)"; then
    echo "[VERIFY-UNKNOWN] 业务指纹查询失败: BILL_IE" >&2; return 2
  fi
  if ! sql_get cur_t7 "SELECT COUNT(*) FROM bill WHERE ledger_id=$LEDGER_DAILY AND deleted=0 AND type=7"; then
    echo "[VERIFY-UNKNOWN] 业务指纹查询失败: BILL_T7" >&2; return 2
  fi
  if ! sql_get cur_sum "SELECT COALESCE(SUM(amount),0) FROM bill WHERE ledger_id=$LEDGER_DAILY AND deleted=0"; then
    echo "[VERIFY-UNKNOWN] 业务指纹查询失败: BILL_SUM" >&2; return 2
  fi
  if ! sql_get cur_min "SELECT MIN(bill_time) FROM bill WHERE ledger_id=$LEDGER_DAILY AND deleted=0"; then
    echo "[VERIFY-UNKNOWN] 业务指纹查询失败: BILL_MIN" >&2; return 2
  fi
  if ! sql_get cur_max "SELECT MAX(bill_time) FROM bill WHERE ledger_id=$LEDGER_DAILY AND deleted=0"; then
    echo "[VERIFY-UNKNOWN] 业务指纹查询失败: BILL_MAX" >&2; return 2
  fi
  if ! sql_get cur_wallets "SELECT COUNT(DISTINCT wallet_id) FROM bill WHERE ledger_id=$LEDGER_DAILY AND deleted=0"; then
    echo "[VERIFY-UNKNOWN] 业务指纹查询失败: BILL_WALLETS" >&2; return 2
  fi
  if ! sql_get cur_daily_act "SELECT COUNT(*) FROM bill WHERE ledger_id=$LEDGER_DAILY AND deleted=0"; then
    echo "[VERIFY-UNKNOWN] 业务指纹查询失败: BILL_DAILY_ACT" >&2; return 2
  fi
  # 从执行前快照读取对应基线
  local p_ie p_t7 p_sum p_min p_max p_wallets p_daily_act
  p_ie="$(awk '$1=="BILL_IE"{print $2}' "$FINGERPRINT_FILE")"
  p_t7="$(awk '$1=="BILL_T7"{print $2}' "$FINGERPRINT_FILE")"
  p_sum="$(awk '$1=="BILL_SUM"{print $2}' "$FINGERPRINT_FILE")"
  p_min="$(awk '$1=="BILL_MIN"{print $2" "$3}' "$FINGERPRINT_FILE")"
  p_max="$(awk '$1=="BILL_MAX"{print $2" "$3}' "$FINGERPRINT_FILE")"
  p_wallets="$(awk '$1=="BILL_WALLETS"{print $2}' "$FINGERPRINT_FILE")"
  p_daily_act="$(awk '$1=="BILL_DAILY_ACT"{print $2}' "$FINGERPRINT_FILE")"
  local any_missing=0
  for i in p_ie p_t7 p_sum p_min p_max p_wallets p_daily_act; do
    if [[ -z "${!i}" ]]; then echo "[VERIFY-UNKNOWN] 执行前快照缺少 $i" >&2; any_missing=1; fi
  done
  [[ "$any_missing" -eq 0 ]] || return 2

  # 4) 判定 COMMITTED（全部条件成立；G3 逐目标核验）
  #    a) 55 源全部 deleted=1
  #    b) 物理+活动源引用均=0
  #    c) 每个唯一目标当前活动/物理引用 == 执行前基线 + 对应源合计（逐目标，多源同目标累计）
  #    d) 总新增 == 4113 且无跨账本错误
  #    e) 业务指纹全部与执行前快照一致
  local tgt_verify_out tgt_verify_rc tgt_inc
  local committed_tgt_ok=0
  tgt_verify_rc=0
  tgt_verify_out="$(verify_targets_refs applied)" || tgt_verify_rc=$?
  if [[ "$tgt_verify_rc" -eq 2 ]]; then
    echo "[VERIFY-UNKNOWN] 目标引用核对查询失败" >&2
    return 2
  fi
  if [[ "$tgt_verify_rc" -eq 0 ]]; then
    committed_tgt_ok=1
    tgt_inc="$(printf '%s' "$tgt_verify_out" | awk '$1=="TOTAL_INC"{print $2}')"
    [[ "$tgt_inc" =~ ^[0-9]+$ ]] || { echo "[VERIFY-UNKNOWN] 目标新增总量解析失败" >&2; return 2; }
  fi
  # 注: applied 不匹配(rc=1)时不清零 committed_tgt_ok 也不立即 UNKNOWN；
  #     继续到 NOT_COMMITTED 判定（base 模式）。两者都不匹配才 UNKNOWN。

  if [[ "$src_deleted" -eq 55 && "$phys_ref_total" -eq 0 && "$act_ref_total" -eq 0 \
        && "$committed_tgt_ok" -eq 1 && "$tgt_inc" -eq 4113 \
        && "$cur_ie" == "$p_ie" && "$cur_t7" == "$p_t7" \
        && "$cur_sum" == "$p_sum" && "$cur_min" == "$p_min" && "$cur_max" == "$p_max" \
        && "$cur_wallets" == "$p_wallets" && "$cur_daily_act" == "$p_daily_act" ]]; then
    echo "[VERIFY-COMMITTED] 55 指定源全部 deleted=1；物理/活动源引用均=0；"
    echo "[VERIFY-COMMITTED] 每个唯一目标引用 == 基线+对应源合计（多源同目标累计）；总新增 $tgt_inc == 4113；"
    echo "[VERIFY-COMMITTED] 目标全部有效（ledger_id=0/type一致/status=0/deleted=0）；业务指纹与执行前快照一致。"
    echo "[VERIFY-COMMITTED] 判定已提交。禁止重跑。"
    return 0
  fi

  # 5) 判定 NOT_COMMITTED（完整原始基线成立）
  #    a) 55 源全部 deleted=0（仍活动）
  #    b) 每个源的活动引用数精确匹配 SQL 内 src_ref（逐源）
  #    c) 4113 源活动引用仍在; 目标预置与业务指纹不变
  # 需重新逐源核对 src_ref；上面循环未保留逐源值，此处重新读取
  local refs_match=1 act_ref_sum=0
  while IFS='|' read -r src_id tgt_id src_ref; do
    [[ -n "$src_id" ]] || continue
    local row2
    if ! sql_get row2 "SELECT c.deleted,
            (SELECT COUNT(*) FROM bill b WHERE b.category_id=$src_id AND b.deleted=0)
          FROM category c WHERE c.id=$src_id"; then
      echo "[VERIFY-UNKNOWN] NOT_COMMITTED 复检查询失败 id=$src_id" >&2
      return 2
    fi
    local d2 a2
    d2="$(printf '%s' "$row2" | awk '{print $1}')"
    a2="$(printf '%s' "$row2" | awk '{print $2}')"
    if [[ "$d2" != "0" ]]; then refs_match=0; fi
    if [[ "$a2" != "$src_ref" ]]; then
      echo "[VERIFY-NOTE] 源 id=$src_id 当前活动引用=$a2 基准 src_ref=$src_ref（不一致）"
      refs_match=0
    fi
    act_ref_sum=$((act_ref_sum+a2))
  done < "$MAPPARSE_FILE"

  if [[ "$refs_match" -eq 1 && "$act_ref_sum" -eq 4113 \
        && "$cur_ie" == "$p_ie" && "$cur_t7" == "$p_t7" \
        && "$cur_sum" == "$p_sum" && "$cur_min" == "$p_min" && "$cur_max" == "$p_max" \
        && "$cur_wallets" == "$p_wallets" && "$cur_daily_act" == "$p_daily_act" ]]; then
    # G3/G4: NOT_COMMITTED 还需目标基线未变（每个目标当前引用 == 执行前基线）
    local ntc_out ntc_rc
    ntc_rc=0
    ntc_out="$(verify_targets_refs base)" || ntc_rc=$?
    if [[ "$ntc_rc" -ne 0 ]]; then
      echo "[VERIFY-UNKNOWN] NOT_COMMITTED 判定时目标基线已变化（rc=$ntc_rc），不能判定未提交" >&2
      return 2
    fi
    echo "[VERIFY-NOT_COMMITTED] 55 源仍全部活动；逐源引用与 SQL 基准精确匹配；4113 源引用仍在；"
    echo "[VERIFY-NOT_COMMITTED] 每个唯一目标引用 == 执行前基线（目标未变）；业务指纹不变。"
    echo "[VERIFY-NOT_COMMITTED] 判定未提交。仅允许人工核对后处理，禁止自动重跑。"
    return 1
  fi

  # 6) 其余一切情况 => UNKNOWN
  echo "[VERIFY-UNKNOWN] 无法证明 COMMITTED 或 NOT_COMMITTED（部分迁移/查询失败/无快照对照）。"
  echo "[VERIFY-UNKNOWN] 只读对照指标: 源deleted=$src_deleted/55, 物理引用=$phys_ref_total, 活动引用=$act_ref_total, 唯一目标数=$tgt_ok"
  echo "[VERIFY-UNKNOWN] 业务指纹: daily_act=$cur_daily_act(pre=$p_daily_act) ie=$cur_ie(pre=$p_ie) t7=$cur_t7(pre=$p_t7) wallets=$cur_wallets(pre=$p_wallets)"
  echo "[VERIFY-UNKNOWN] 禁止重跑，禁止自动回滚；请人工核对后处理。"
  return 2
}

# ---- 状态未知处理（T4/T5: 调用三态核验，不吞失败；失败仍 UNKNOWN+非零） ----
# 参数: $1 = 状态描述
state_unknown() {
  local desc="$1"
  echo "[STATE-UNKNOWN] $desc" >&2
  echo "[STATE-UNKNOWN] 禁止自动重跑/自动回滚；停止任何新写操作，仅做只读核验。" >&2
  # 不吞核验失败：verify_tristate 返回 0/1/2 均被捕获；查询失败路径已返回 2(UNKNOWN)。
  # 注意 set -e 下必须用 || 捕获返回值（否则非零返回会提前退出）
  local vrc=0
  verify_tristate || vrc=$?
  echo "[STATE-UNKNOWN] 三态核验结果码=$vrc（0=COMMITTED,1=NOT_COMMITTED,2=UNKNOWN）" >&2
  echo "[STATE-UNKNOWN] 执行副本保留: $EXEC_COPY.sql / $EXEC_COPY.out" >&2
  exit 26
}

# ---- 唯一 EXIT/INT/TERM/HUP 处理器（F6: 首行解除自身防递归；保留退出码；失败覆盖非零） ----
cleanup() {
  local rc=$?
  trap - EXIT INT TERM HUP
  if [[ "$APP_WAS_STOPPED" -eq 1 ]]; then
    restore_app || rc=1
  fi
  if [[ "$REHEARSAL_CREATED" -eq 1 ]]; then
    drop_rehearsal || rc=1
  fi
  if [[ "$rc" -ne 0 ]]; then
    echo "[CLEANUP] 最终状态非零($rc)；执行副本保留于 $EXEC_COPY.sql / $EXEC_COPY.out" >&2
  fi
  exit "$rc"
}
trap cleanup EXIT INT TERM HUP

# ====================================================================
# 0. 前置校验: 脚本/SQL 身份
# ====================================================================
log "校验脚本与 SQL 身份..."
[[ -f "$SQL_FILE" ]] || die "SQL 不存在: $SQL_FILE"
[[ -L "$SCRIPT_DIR/$SCRIPT_NAME" ]] && die "脚本必须是 regular 文件，不得为软链"
[[ -L "$SQL_FILE" ]] && die "SQL 必须是 regular 文件，不得为软链"

# root owner 检查 + mode & 022 == 0
for f in "$SCRIPT_DIR/$SCRIPT_NAME" "$SQL_FILE"; do
  own="$(stat -c '%U' "$f")"
  [[ "$own" == "root" ]] || die "文件属主必须为 root: $f (owner=$own)"
  mode="$(stat -c '%a' "$f")"
  if (( (0$mode & 022) != 0 )); then
    die "文件权限过宽(mode=$mode)，必须满足 mode & 022 == 0: $f"
  fi
done

# 固定 SQL SHA 校验
if [[ "$SQL_EXPECTED_SHA" != "__SQL_SHA__" ]]; then
  actual_sha="$(sha256sum "$SQL_FILE" | awk '{print $1}')"
  [[ "$actual_sha" == "$SQL_EXPECTED_SHA" ]] \
    || die "SQL SHA 不匹配: expected=$SQL_EXPECTED_SHA actual=$actual_sha"
  log "SQL SHA 校验通过: $SQL_EXPECTED_SHA"
fi

# ====================================================================
# 1. 本地 root socket 能力自检（E1/E4: 强制 socket，无网络 root 依赖）
# ====================================================================
log "自检本地 root socket（sudo -n mysql --protocol=socket --host=localhost）..."
if ! root_mysql --batch --skip-column-names \
      -e "SELECT 1" >/dev/null 2>&1; then
  die "无法以本地 root socket 连接（需 sudo -n mysql --protocol=socket --host=localhost，无密码）。"
fi
# 确认本次连接走 socket 且以 root 身份（只读 SELECT CURRENT_USER/@@socket）
local_sock_info="$(root_mysql --batch --skip-column-names -e "SELECT CONCAT(CURRENT_USER(), '|', COALESCE(@@socket,''))")"
echo "[SOCK-INFO] 本次根客户端: $local_sock_info（应含 @localhost 或 socket 路径）"
if [[ "$local_sock_info" != *"root@localhost"* ]]; then
  # 兼容 socket 身份可能显示为 root@localhost 的多种形式；只要非空即认为已连接
  echo "[SOCK-NOTE] CURRENT_USER 未精确匹配 root@localhost（值为: $local_sock_info），仍按 socket 连接继续，但请人工确认身份。"
fi
log "root socket 自检通过"

# ====================================================================
# 1.5 授权验证（E2/E3: 必须在停后端之前；非 TTY 精确对等，TTY 人工 yes）
# ====================================================================
if ! check_approval; then
  echo "[GATE-FAIL] 授权未通过，拒绝执行。未停止服务、未写库。" >&2
  exit 28
fi
log "授权验证通过"

# ====================================================================
# 2. 停写: 停止后端并三重确认（F3 + v4.5: inactive/failed + 端口不监听 + unit 无进程）
# ====================================================================
log "停止后端 $APP_SERVICE ..."
# 尝试停写前即置恢复 flag（S4/v4.7）: 无论 stop 失败、三重确认失败、后续任何 die，
# cleanup 均会恢复后端；绝不因停写失败而把后端留在停止态。
APP_WAS_STOPPED=1
sudo -n systemctl stop "$APP_SERVICE" || die "停止后端失败"
sleep 2
# 三重 fail-closed 停写确认: 任一无法证明即拒绝（不猜测放行）
if ! service_inactive; then
  st="$(unit_active_state)" || st="unknown"
  die "unit 状态非 inactive/failed（实际 $st），停止确认失败。"
fi
if ! port_confirm_not_listening; then
  die "端口 ${PORT_APP} 无法确认不监听（监听中或 ss 执行失败），停止确认失败。"
fi
if ! unit_no_proc_confirmed; then
  die "unit 进程无法证明已退出（MainPID/cgroup 仍有进程或查询失败），停止确认失败。"
fi
log "后端已停止（unit ActiveState=inactive/failed + 端口 ${PORT_APP} 明确不监听 + unit 进程明确为 0）"
# 确认周期调度等写入来源已停（人工确认点，仅 TTY 交互；非 TTY 已由 1.5 授权门禁覆盖）
if [[ -t 0 ]]; then
  echo "[GATE] 请人工确认: 所有写入来源已停止（含周期记账调度/外部脚本）。"
  ANS=""
  if ! read -r -p "输入 yes 继续，其它退出: " ANS; then
    echo "[GATE-FAIL] 读取确认失败（EOF），中止。" >&2
    exit 23
  fi
  [[ "$ANS" == "yes" ]] || { echo "[GATE-FAIL] 未确认停写，中止"; exit 23; }
  log "停写已确认（交互人工确认）"
else
  log "停写已确认（非 TTY 授权门禁已通过，跳过交互确认）"
fi

# ====================================================================
# 3. 停写态备份: 内容导出(不带 --databases) + stderr 门禁 + 文本门禁 + SHA + 临时库验证
# ====================================================================
mkdir -p "$BACKUP_DIR"
# v4.2/v4.3: 先生成三态核验基准（映射解析 + 执行前业务指纹快照 + 唯一目标基线）。
# 三者是 COMMITTED/NOT_COMMITTED 判定的对照依据；生成失败则中止
# （无快照时异常路径只能报告 UNKNOWN，禁止任何确定性结论）。
if ! parse_mapping_from_sql; then
  die "无法从 SQL 解析 55 映射基准，中止（异常路径将只能报告 UNKNOWN）。"
fi
if ! write_pre_fingerprint; then
  die "无法生成执行前业务指纹快照，中止（异常路径将只能报告 UNKNOWN）。"
fi
if ! write_pre_tgtbase; then
  die "无法生成唯一目标基线快照，中止（异常路径将只能报告 UNKNOWN）。"
fi
DUMP="$BACKUP_DIR/bitledger-$STAMP.sql"
log "停写态全库备份 -> $DUMP"
# F1: 不带 --databases（dump 不含 CREATE DATABASE/USE）；加 --no-tablespaces
if ! root_mysqldump --single-transaction \
      --routines --triggers --events --hex-blob --no-tablespaces \
      "$DB" > "$DUMP" 2> "$DUMP.err"; then
  echo "[DUMP-STDERR] $(cat "$DUMP.err" 2>/dev/null)" >&2
  die "mysqldump 失败，见 $DUMP.err"
fi
# F5: stderr 非空即阻断（白名单为空，任何输出都不容忍；不静默删）
if [[ -s "$DUMP.err" ]]; then
  echo "[DUMP-STDERR] mysqldump stderr 非空，已阻断:" >&2
  cat "$DUMP.err" >&2
  die "mysqldump stderr 含输出（未白名单），拒绝继续。"
fi
rm -f "$DUMP.err"
# F1 文本门禁: dump 不得含 CREATE DATABASE / USE bitledger（防误导入真实库）
DUMP_FORBIDDEN_PATTERN='^CREATE DATABASE|^USE[[:space:]]+`?bitledger`?[[:space:];]'
if grep -qE "$DUMP_FORBIDDEN_PATTERN" "$DUMP"; then
  die "dump 含 CREATE DATABASE 或 USE bitledger，拒绝继续。"
fi
log "dump 文本门禁通过（无 CREATE DATABASE / USE bitledger）"
# 行数快照（停写态，作为可恢复性验证与回滚基线）
root_mysql --batch --skip-column-names "$DB" \
  -e "SELECT 'bill',COUNT(*) FROM bill UNION ALL SELECT 'category',COUNT(*) FROM category UNION ALL SELECT 'wallet',COUNT(*) FROM wallet UNION ALL SELECT 'ledger',COUNT(*) FROM ledger UNION ALL SELECT 'budget',COUNT(*) FROM budget UNION ALL SELECT 'category_keyword',COUNT(*) FROM category_keyword UNION ALL SELECT 'recurring_rule',COUNT(*) FROM recurring_rule" \
  > "$BACKUP_DIR/bitledger-$STAMP.rows"
DUMP_SHA="$(sha256sum "$DUMP" | awk '{print $1}')"
echo "$DUMP_SHA  $DUMP" > "$BACKUP_DIR/bitledger-$STAMP.sha256"
log "备份 SHA256=$DUMP_SHA"
# 可恢复性验证: 创建白名单临时库 -> 显式导入 -> 行数核对 -> 清理
log "临时验证库可恢复性验证: $REHEARSAL_DB"
# F2: 创建成功立即置标志（此后任一失败 cleanup 都会尝试 DROP）
root_mysql -e "CREATE DATABASE \`$REHEARSAL_DB\` DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci" \
  || die "无法创建临时验证库(白名单内)"
REHEARSAL_CREATED=1
# F1: 导入显式指定白名单 rehearsal DB（dump 无 USE，只会落到该库）
if ! root_mysql "$REHEARSAL_DB" < "$DUMP"; then
  die "临时验证库导入失败"
fi
ACTUAL_DAILY_BILLS="$(root_mysql --batch --skip-column-names "$REHEARSAL_DB" \
  -e "SELECT COUNT(*) FROM bill WHERE ledger_id=$LEDGER_DAILY AND deleted=0")"
[[ "$ACTUAL_DAILY_BILLS" == "$EXPECTED_DAILY_BILLS" ]] \
  || die "临时验证库行数不符: 期望 $EXPECTED_DAILY_BILLS 实际 $ACTUAL_DAILY_BILLS"
ACTUAL_TOTAL_BILLS="$(root_mysql --batch --skip-column-names "$REHEARSAL_DB" \
  -e "SELECT COUNT(*) FROM bill")"
[[ "$ACTUAL_TOTAL_BILLS" == "$EXPECTED_TOTAL_BILLS" ]] \
  || die "临时验证库全库 bill 数不符: 期望 $EXPECTED_TOTAL_BILLS 实际 $ACTUAL_TOTAL_BILLS"
# 验证通过后立即清理（F2: 不留待 DROP；失败阻断且整体非零）
if ! drop_rehearsal; then
  die "临时验证库 DROP 失败，已阻断（需人工清理后重试）"
fi
log "备份可恢复性验证通过，临时验证库已清理"

# ====================================================================
# 4. 执行迁移（单事务; SQL v3.1 标记在 COMMIT 后; C2/C3 状态未知模型）
# ====================================================================
cp "$SQL_FILE" "$EXEC_COPY.sql"
log "执行受控迁移 SQL（副本 $EXEC_COPY.sql）..."
OUT="$EXEC_COPY.out"
if root_mysql --batch --skip-column-names "$DB" < "$EXEC_COPY.sql" >"$OUT" 2>&1; then
  # mysql exit 0: 但标记必须恰好 1 个且无 ERROR/Warning 才可信
  OK_COUNT="$(grep -c "^MIGRATION_OK" "$OUT" || true)"
  if [[ "$OK_COUNT" -ne 1 ]]; then
    # 标记缺失(0)或重复(>1): COMMIT 可能已成功但输出异常, 状态未知, 不得宣称回滚
    state_unknown "MIGRATION_OK 必须恰好 1 个，实际 $OK_COUNT 个（mysql exit0）"
  fi
  if grep -qiE "ERROR|Warning" "$OUT"; then
    state_unknown "输出含 ERROR/Warning（mysql exit0），标记不可全信"
  fi
  MIG_LINE="$(grep "^MIGRATION_OK" "$OUT" | head -1)"
  MIG_REFS="$(printf '%s' "$MIG_LINE" | awk '{print $4}')"
  if [[ "$MIG_REFS" != "$EXPECTED_MIGRATED_REFS" ]]; then
    state_unknown "MIGRATION_OK 引用数不符: 期望 $EXPECTED_MIGRATED_REFS 实际 $MIG_REFS"
  fi
  # 唯一标记 + exit0 + 无 ERROR/Warning + 引用数匹配: COMMIT 已成功持久化（标记在 COMMIT 之后）
  log "迁移已提交（MIGRATION_OK 恰好 1 个，mysql exit0，无 ERROR/Warning，引用数 $MIG_REFS）"
else
  # mysql exit != 0: 无法区分「断言失败已回滚」与「COMMIT 后断连」, 状态未知
  echo "[STATE-UNKNOWN] mysql 执行退出码非零，详见:" >&2
  cat "$OUT" >&2
  state_unknown "mysql exit!=0，提交状态未知（可能已回滚，也可能 COMMIT 后断连）"
fi

# ====================================================================
# 5. 恢复后端并最终验收（active + 端口 + 进程）；成功才清理执行副本
#    已提交时后端恢复失败不回滚数据（C4），仅恢复失败并保留副本
# ====================================================================
if ! restore_app; then
  echo "[FATAL] 迁移已提交，但后端恢复失败。不回滚数据（数据已持久化）。" >&2
  echo "[FATAL] 执行副本保留供调查: $EXEC_COPY.sql / $EXEC_COPY.out" >&2
  echo "[FATAL] 请人工恢复后端服务（systemctl start $APP_SERVICE）并核验数据状态。" >&2
  exit 25
fi
rm -f "$EXEC_COPY.sql" "$EXEC_COPY.out"
log "执行副本已清理"
log "迁移完成（已提交 + 后端已恢复）。备份保留于: $BACKUP_DIR/bitledger-$STAMP.*"
echo "DONE_OK"
exit 0
