#!/bin/bash
# =====================================================================
# BitLedger 生产 category.icon 补齐 —— 受控执行脚本（V8 返修版）
# 2026-09-24  |  V8 = Reviewer V7 三项阻断修复（用户批准继续；不改 SQL/映射/login）
#
# V8 修复：
#  1) /tmp SQL 副本仅在整个生产流程成功（SQL 执行 + 后验收 + 后端恢复成功、最终
#     FINAL_STATUS=0）后删除；任何失败保留并报告路径/SHA 供调查，不自动删。
#  2) SQL 文件组写或其他写权限（0664/0666 等）FATAL 拒绝；继续强制 regular file、
#     非软链、owner root 或当前执行用户、固定 SHA；权限/SHA 检查后立即执行以缩小
#     TOCTOU（在 check_sql_integrity 末尾紧接 run_sql）。
#  3) 所有 sudo -n mysql root 调用（sudo 预检、CREATE/import/COUNT/DROP/cleanup/最终
#     SQL）显式 --protocol=socket；不得走 host/port。
#  4) 最终 SQL 由 sudo -n mysql --protocol=socket --batch --raw --default-character-set=utf8mb4
#     bitledger < SQL 本地 root socket 一次性执行；无 --force、无网络 root、无凭据、无 GRANT。
#  5) 业务预检/后验收仍优先 app 账号只读；root 仅用于临时验证库及一次性最终 SQL。
#
# V6/V7 修复（保留）：
#  - mysqldump --no-tablespaces（app 账号导出）
#  - 临时验证库 sudo root socket 无 --force + 白名单库名 category_backup_verify_[0-9]+
#  - STOP_COMMAND_SUCCEEDED / BACKEND_CONFIRMED_STOPPED 双标志；trap EXIT/INT/TERM/HUP
# V7 变更（相对 V6）：
#  a) 最终 SQL 执行：sudo -n mysql --batch --raw --default-character-set=utf8mb4 bitledger
#     < category_icon_fix_prod.sql（root@localhost socket；无 --force、无网络 root、
#     无密码/凭据、无 GRANT）。业务预检/后验收仍优先 app 账号只读；root 仅用于
#     临时验证库及一次性最终 SQL。
#  b) 执行前防篡改核对：固定 SQL_SHA256=EBCE4BED8... 强制比对；非软链；所有者
#     root/当前用户；权限检查；sudo 非交互可用性预检。失败即拒绝执行。
#  c) SQL 输出与退出码严格检查（验收要求唯一 COMMIT_OK、无 ERROR/Warning）；
#     失败时连接关闭自动 ROLLBACK 并由 trap 恢复后端。
#  d) 执行后清理 /tmp SQL 副本（SQL 含内部目标 ID，不保留执行副本）。
#  e) 保留停写态新备份；之前两份备份也不删除。
#
# V6 修复（保留）：
#  a) mysqldump --no-tablespaces（app 账号导出）
#  b) 临时验证库 CREATE/导入/COUNT/DROP/cleanup重试 用 sudo -n mysql root socket
#  c) sudo 验证无 --force；临时库名白名单 category_backup_verify_[0-9]+ 防注入
# V6 修复（相对 V5）：
#  a) mysqldump 增加 --no-tablespaces（app 账号导出，消除 PROCESS 权限告警）
#  b) 临时验证库 CREATE/导入/COUNT/DROP/cleanup重试 统一改用服务器本地
#     sudo -n mysql（root@localhost socket，无密码、无网络 root、不修改 GRANT）
#  c) sudo root 验证步骤无 --force：检查退出码与 ERROR/Warning；临时库名受控
#     白名单格式（category_backup_verify_[0-9]+）并正确反引号引用，防注入
#  d) 业务生产库只读查询与最终 SQL 更新仍使用原 app 账号（DB_USER/MYSQL_PWD）
#  e) 已生成但未用于更新的备份保留不删；每次执行重新生成停写态备份
# V4 返修要点（对应 Reviewer 最后 3 阻断）：
#  1) 临时验证库导入移除 --force：mysql 退出码=0 且输出不含 ERROR/Warning 才继续
#     COUNT 校验；stdout/stderr 进受控日志；日志不泄凭据（DB_PASS 仅存 MYSQL_PWD，
#     命令不含明文密码）；完成后 DROP 验证库并清理日志中的敏感上下文。
#  2) 临时验证库 DROP 失败 → 整体失败（阻止生产 UPDATE）；cleanup 再次尝试 DROP，
#     仍失败则 FINAL_STATUS=1 并明确报告数据残留位置（验证库名）。
#  3) 顺序调整：先注册 trap → stop backend 并确认进程/端口已停 →
#     查询停写态 live count → mysqldump category → SHA/INSERT 行数比较 →
#     临时库无 force 恢复验证 + COUNT 校验 → 运行生产 SQL → 验收 → cleanup 重启。
#     任何备份/校验失败由 trap（EXIT cleanup）重启后端且不执行 UPDATE。
#  4) 备份对应停写状态（mysqldump 在停后端后执行，应用所需 DB 权限此时仍可用）。
#  5) 失败语义：SQL 断言失败 → mysql 非零 → 立即退出（连接关闭自动 ROLLBACK）；
#     已 COMMIT 后验收失败 → 不自动整表恢复，停止并报告（人工裁决）。
# =====================================================================
set -euo pipefail

SQL_FILE="${SQL_FILE:-/tmp/category_icon_fix_prod.sql}"
# 已评审最终 SQL 的固定 SHA-256（防止执行错误文件；执行前强制核对）
SQL_SHA256="EBCE4BED8FC3C0AE3DCD893B71D8BF1D44EE8E3746FA5CEDEF17E912BEC58AE5"
DB_HOST="${DB_HOST:-127.0.0.1}"
DB_PORT="${DB_PORT:-3306}"
APP_PORT="${APP_PORT:-48080}"
SVC="${SVC:-bitledger.service}"
BACKUP_DIR="${BACKUP_DIR:-/var/lib/bitledger/backup}"
VERIFY_DB_PREFIX="category_backup_verify"
TS="$(date +%Y%m%d-%H%M%S)"
BK_FILE="$BACKUP_DIR/category-icon-B-$(date +%Y%m%d)-$TS.sql"
BK_SHA="$BK_FILE.sha256"
RESULT_LOG="${RESULT_LOG:-/tmp/category_icon_fix_$TS.log}"
SQLOUT="$RESULT_LOG.sqlout"
VERIFY_OUT="$RESULT_LOG.verifyout"
FINAL_STATUS=1
# 停止标志（区分「stop 命令已成功发出」与「进程/端口确认已停」）：
# - STOP_COMMAND_SUCCEEDED：systemctl stop 成功返回即置位（无论后续确认是否通过，
#   EXIT trap 都必须尝试恢复服务，防止服务处于半停止状态被遗留）
# - BACKEND_CONFIRMED_STOPPED：进程无 + 端口未监听全部确认通过后才置位
# cleanup 中两者任一为真都调用 restart_backend（restart 成功后清两个标志防重复）
STOP_COMMAND_SUCCEEDED=0
BACKEND_CONFIRMED_STOPPED=0
VERIFY_DB=""
# DB 连接参数：优先外部预置（运维显式注入），否则由 db_conn() 从进程环境提取
DB_USER="${DB_USER:-}"; DB_PASS="${DB_PASS:-}"; DB_NAME="${DB_NAME:-}"

log() { echo "[$(date +%H:%M:%S)] $*" | tee -a "$RESULT_LOG"; }

# ---- 提取 DB 连接（仅内存变量；命令不含明文密码） ----
db_conn() {
  if [ -n "${DB_USER:-}" ] && [ -n "${DB_PASS:-}" ] && [ -n "${DB_NAME:-}" ]; then
    log "DB 连接参数来自外部预置（不读进程环境）"
    export MYSQL_PWD="$DB_PASS"
    return 0
  fi
  local pid; pid=$(pgrep -f bitledger-api.jar | head -1 || true)
  [ -n "$pid" ] || { log "FATAL: 未找到 bitledger-api.jar 进程，无法提取 DB 连接"; return 1; }
  local envs; envs=$(tr '\0' '\n' < "/proc/$pid/environ" 2>/dev/null)
  DB_USER=$(echo "$envs" | grep '^DB_USERNAME=' | cut -d= -f2-)
  DB_PASS=$(echo "$envs" | grep '^DB_PASSWORD=' | cut -d= -f2-)
  DB_NAME=$(echo "$envs" | grep '^DB_URL=' | cut -d= -f2- | sed -E 's#.*mysql://[^/]+/([A-Za-z0-9_]+).*#\1#')
  if [ -z "${DB_USER:-}" ] || [ -z "${DB_PASS:-}" ] || [ -z "${DB_NAME:-}" ]; then
    log "FATAL: DB 连接参数提取不完整"; return 1
  fi
  export MYSQL_PWD="$DB_PASS"
  return 0
}

# ---- 生产 category 行数（停写态） ----
prod_count() {
  mysql --batch --skip-column-names -h"$DB_HOST" -P"$DB_PORT" -u"$DB_USER" "$DB_NAME" \
    -e "SELECT COUNT(*) FROM category;"
}

# ---- 解析 dump 中 category 数据行数（--skip-extended-insert 每行一条 INSERT） ----
dump_data_rows() {
  grep -c "^INSERT INTO \`category\` VALUES" "$BK_FILE" || true
}

# ---- 停后端并验证（进程/端口确认已停） ----
# 关键：systemctl stop 成功返回后【立即】置 STOP_COMMAND_SUCCEEDED=1，
#       保证即使后续进程/端口确认失败，EXIT trap 的 cleanup 也必然尝试恢复服务。
stop_backend() {
  log "=== 停后端 $SVC ==="
  if ! systemctl stop "$SVC"; then
    log "FATAL: systemctl stop 命令失败（服务未发出停止）"
    return 1
  fi
  STOP_COMMAND_SUCCEEDED=1
  log "systemctl stop 已成功返回（STOP_COMMAND_SUCCEEDED=1，cleanup 将确保尝试恢复）"
  local i
  for i in $(seq 1 30); do
    if ! systemctl is-active --quiet "$SVC" && ! pgrep -f bitledger-api.jar >/dev/null 2>&1; then break; fi
    sleep 1
  done
  if systemctl is-active --quiet "$SVC" || pgrep -f bitledger-api.jar >/dev/null 2>&1; then
    log "FATAL: 后端未能停止（进程仍存活）——cleanup 将尝试恢复"
    return 1
  fi
  if ss -tlnp 2>/dev/null | grep -q ":$APP_PORT "; then
    log "FATAL: 端口 $APP_PORT 仍被监听——cleanup 将尝试恢复"
    return 1
  fi
  BACKEND_CONFIRMED_STOPPED=1
  log "后端已确认停止（进程无、端口 $APP_PORT 未监听，BACKEND_CONFIRMED_STOPPED=1）"
  return 0
}

# ---- 停写态备份 + 完整性验证（V6：--no-tablespaces + sudo root socket 验证库） ----
# 权限模型：业务导出用 app 账号；验证库 CREATE/导入/COUNT/DROP 用服务器本地
# sudo -n mysql（root@localhost socket，无密码、无网络 root、不修改 GRANT）。
backup() {
  log "=== 备份 category（--skip-extended-insert --no-tablespaces，停写态） ==="
  # 停写态 live count（后端已停，此时无新写入）
  local live; live=$(prod_count)
  log "停写态 category 行数=$live"

  mysqldump -h"$DB_HOST" -P"$DB_PORT" -u"$DB_USER" "$DB_NAME" category \
    --single-transaction --skip-lock-tables --set-gtid-purged=OFF --skip-extended-insert --no-tablespaces \
    > "$BK_FILE" 2>>"$RESULT_LOG"
  sha256sum "$BK_FILE" > "$BK_SHA"
  cat "$BK_SHA" >> "$RESULT_LOG"

  # 结构段可读性
  grep -q "CREATE TABLE \`category\`" "$BK_FILE" || { log "FATAL: 备份缺 CREATE TABLE category 段"; return 1; }
  # 数据行数解析与停写态 live count 精确比较
  local drows; drows=$(dump_data_rows)
  log "dump 数据行数=$drows"
  [ "$drows" -eq "$live" ] || { log "FATAL: dump 行数($drows) ≠ 停写态生产行数($live)"; return 1; }

  # sudo root socket 可用性门禁（显式 --protocol=socket）：不可用 → 安全失败（不 UPDATE，cleanup 恢复后端）
  if ! sudo -n mysql --protocol=socket -e "SELECT 1" > /dev/null 2>&1; then
    log "FATAL: sudo -n mysql root socket（--protocol=socket）不可用（验证库无法执行），安全失败"
    return 1
  fi

  # 临时验证库：库名受控白名单格式（前缀 + 数字时间戳），防命令/SQL 注入
  local ts_safe; ts_safe=$(echo "$TS" | sed -E 's/[^0-9]//g')
  VERIFY_DB="${VERIFY_DB_PREFIX}_${ts_safe}"
  case "$VERIFY_DB" in
    category_backup_verify_[0-9]*) ;;
    *) log "FATAL: 临时库名不符合白名单格式: $VERIFY_DB"; return 1 ;;
  esac
  log "临时验证库: $VERIFY_DB"

  # CREATE DATABASE（root socket；--force 禁用：失败即整体失败）
  # CREATE DATABASE（root socket --protocol=socket；--force 禁用：失败即整体失败）
  sudo -n mysql --protocol=socket -e "CREATE DATABASE \`$VERIFY_DB\` CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;" > "$VERIFY_OUT" 2>&1 \
    || { log "FATAL: 创建验证库失败（退出码非零）"; cat "$VERIFY_OUT" >> "$RESULT_LOG" || true; return 1; }
  if grep -qE "ERROR|Warning" "$VERIFY_OUT"; then
    log "FATAL: 创建验证库输出含 ERROR/Warning"; cat "$VERIFY_OUT" >> "$RESULT_LOG" || true; return 1
  fi

  # dump 导入验证库（root socket --protocol=socket；无 --force，退出码=0 且输出无 ERROR/Warning）
  set +e
  sudo -n mysql --protocol=socket "$VERIFY_DB" < "$BK_FILE" > "$VERIFY_OUT" 2>&1
  local vrc=$?
  set -e
  if [ "$vrc" -ne 0 ]; then
    log "FATAL: 验证库导入 mysql 退出码=$vrc（非零）"
    cat "$VERIFY_OUT" >> "$RESULT_LOG" || true
    return 1
  fi
  if grep -qE "ERROR|Warning" "$VERIFY_OUT"; then
    log "FATAL: 验证库导入输出含 ERROR/Warning"
    cat "$VERIFY_OUT" >> "$RESULT_LOG" || true
    return 1
  fi

  # COUNT 校验（root socket --protocol=socket）
  local vcnt
  vcnt=$(sudo -n mysql --protocol=socket --batch --skip-column-names "$VERIFY_DB" -e "SELECT COUNT(*) FROM category;" 2>>"$RESULT_LOG")
  log "验证库 category 行数=$vcnt"
  [ "$vcnt" -eq "$live" ] || { log "FATAL: 验证库行数($vcnt) ≠ 停写态生产行数($live)"; return 1; }

  # DROP 验证库（root socket --protocol=socket）：失败 → 整体失败（阻止生产 UPDATE）
  if ! sudo -n mysql --protocol=socket -e "DROP DATABASE IF EXISTS \`$VERIFY_DB\`;" > "$VERIFY_OUT" 2>&1; then
    log "FATAL: DROP 临时验证库失败（残留: $VERIFY_DB），阻止生产 UPDATE"
    return 1
  fi
  VERIFY_DB=""
  log "备份解析/恢复验证通过（验证库已删除）"
  return 0
}

# ---- 最终 SQL 执行前防篡改核对：固定 SHA + regular 非软链 + 所有者 + 权限严格 + sudo socket ----
# 权限规则：任何组写/其他写（group/other w）一律 FATAL；owner 须 root 或当前执行用户；
# regular file 且非软链；固定 SHA 强制比对。核对通过后立即执行（缩小 TOCTOU 窗口）。
check_sql_integrity() {
  log "=== 核对最终 SQL 完整性 ==="
  # 不允许软链
  if [ -L "$SQL_FILE" ]; then log "FATAL: SQL 文件是软链，拒绝执行"; return 1; fi
  # 必须 regular file
  if [ ! -f "$SQL_FILE" ] || [ "$(stat -c '%F' "$SQL_FILE" 2>/dev/null)" != "regular file" ]; then
    log "FATAL: SQL 文件非 regular file，拒绝执行"; return 1
  fi
  # 所有者：root 或当前执行用户
  local owner; owner=$(stat -c '%U' "$SQL_FILE" 2>/dev/null)
  if [ "$owner" != "root" ] && [ "$owner" != "$(id -un)" ]; then
    log "FATAL: SQL 文件所有者非 root/当前用户（$owner）"; return 1
  fi
  # 权限：数字 mode（GNU stat %a）按八进制位判断组/他写 —— (mode & 022) != 0 即 FATAL。
  # 兼容常见 3/4 位 mode（如 0644/644），并校验输入只含 [0-7]。
  local mode; mode=$(stat -c '%a' "$SQL_FILE" 2>/dev/null)
  if [ -z "$mode" ] || ! echo "$mode" | grep -qE '^[0-7]{3,4}$'; then
    log "FATAL: SQL 文件 mode 非法或无法读取（mode='$mode'），拒绝执行"; return 1
  fi
  if [ $(( 8#$mode & 8#22 )) -ne 0 ]; then
    log "FATAL: SQL 文件 mode $mode 含组写或他写位（&022≠0），拒绝执行"; return 1
  fi
  log "SQL 文件 mode $mode（owner=$owner，&022=0）可接受"
  # 固定 SHA 核对
  local got; got=$(sha256sum "$SQL_FILE" | awk '{print $1}')
  got=$(echo "$got" | tr 'a-f' 'A-F')
  if [ "$got" != "$SQL_SHA256" ]; then
    log "FATAL: SQL SHA 不匹配（期望 $SQL_SHA256，实际 $got），拒绝执行"
    return 1
  fi
  log "SQL SHA 核对通过（$SQL_SHA256）"
  # sudo 非交互可用性预检（显式 --protocol=socket；无密码、无网络、无凭据落盘）
  if ! sudo -n mysql --protocol=socket -e "SELECT 1" > /dev/null 2>&1; then
    log "FATAL: sudo -n mysql root socket（--protocol=socket）不可用，拒绝执行最终 SQL"
    return 1
  fi
  log "sudo -n mysql root socket（--protocol=socket）可用"
  return 0
}

# ---- 运行最终 SQL（root socket 一次性执行；无 --force；失败连接关闭自动 ROLLBACK） ----
# 删除时机：仅当整个生产流程成功（SQL 执行 + 后验收 + 后端恢复、最终 FINAL_STATUS=0）后删除；
# 任何失败保留 /tmp SQL 副本并报告路径/SHA 供调查，不自动删。
run_sql() {
  log "=== 执行最终 SQL（sudo -n mysql --protocol=socket root，batch 非 --force） ==="
  set +e
  sudo -n mysql --protocol=socket --batch --raw --default-character-set=utf8mb4 "$DB_NAME" < "$SQL_FILE" > "$SQLOUT" 2>&1
  local rc=$?
  set -e
  cat "$SQLOUT" >> "$RESULT_LOG"
  log "mysql 退出码=$rc"
  return $rc
}

# ---- 强校验 ----
verify() {
  log "=== 验收 ==="
  local out; out=$(cat "$SQLOUT" 2>/dev/null || true)
  if echo "$out" | grep -qE "ERROR|Warning"; then log "FAIL: SQL 输出含 ERROR/Warning"; return 1; fi
  local ok_count; ok_count=$(echo "$out" | grep -c "COMMIT_OK" || true)
  if [ "$ok_count" -ne 1 ]; then log "FAIL: COMMIT_OK 数量=$ok_count（须恰为 1）"; return 1; fi
  log "验收通过：无 ERROR/Warning，且恰 1 个 COMMIT_OK"
  return 0
}

# ---- 重启后端 + 健康检查 ----
restart_backend() {
  local max_try="${RESTART_MAX_TRY:-60}"
  log "=== 恢复: 重启后端 $SVC（最多 ${max_try} 次探测） ==="
  if systemctl is-active --quiet "$SVC" && ss -tlnp 2>/dev/null | grep -q ":$APP_PORT "; then
    log "后端已处于运行状态（端口 $APP_PORT 监听中），无需重启"
    return 0
  fi
  systemctl start "$SVC"
  local i
  for i in $(seq 1 "$max_try"); do
    if ss -tlnp 2>/dev/null | grep -q ":$APP_PORT " && systemctl is-active --quiet "$SVC"; then
      log "后端已重启：端口 $APP_PORT 监听中，systemd active"
      return 0
    fi
    sleep 2
  done
  log "FAIL: 后端重启后端口 $APP_PORT 未监听（超时）"
  return 1
}

# ---- cleanup：任何退出都尝试恢复后端 + 兜底 DROP 验证库（防递归：先清 trap） ----
cleanup() {
  trap - EXIT INT TERM HUP
  if [ -n "$VERIFY_DB" ]; then
    log "cleanup: 尝试再次 DROP 临时验证库 $VERIFY_DB"
    if ! sudo -n mysql --protocol=socket -e "DROP DATABASE IF EXISTS \`$VERIFY_DB\`;" >>"$RESULT_LOG" 2>&1; then
      log "FATAL: cleanup DROP 验证库仍失败；数据残留位置: $VERIFY_DB（需人工清理）"
      FINAL_STATUS=1
    else
      log "cleanup: 验证库已清理"
    fi
  fi
  # 恢复服务：STOP_COMMAND_SUCCEEDED 或 BACKEND_CONFIRMED_STOPPED 任一为真都必须尝试
  if [ "$STOP_COMMAND_SUCCEEDED" = "1" ] || [ "$BACKEND_CONFIRMED_STOPPED" = "1" ]; then
    log "cleanup: 尝试恢复后端（STOP_COMMAND_SUCCEEDED=$STOP_COMMAND_SUCCEEDED, BACKEND_CONFIRMED_STOPPED=$BACKEND_CONFIRMED_STOPPED）"
    if restart_backend; then
      STOP_COMMAND_SUCCEEDED=0
      BACKEND_CONFIRMED_STOPPED=0
    else
      log "FATAL: 后端恢复失败，整体失败"
      FINAL_STATUS=1
    fi
  fi
  # /tmp SQL 副本删除时机：仅全流程成功（FINAL_STATUS=0 且后端已恢复）后删除；
  # 任何失败保留并报告路径/SHA 供调查，不自动删。
  if [ "$FINAL_STATUS" = "0" ] && [ "$STOP_COMMAND_SUCCEEDED" = "0" ] && [ "$BACKEND_CONFIRMED_STOPPED" = "0" ]; then
    if [ -f "$SQL_FILE" ] && [[ "$SQL_FILE" == /tmp/* ]]; then
      local sfile_sha; sfile_sha=$(sha256sum "$SQL_FILE" | awk '{print $1}')
      rm -f "$SQL_FILE" && log "全流程成功：已删除 /tmp SQL 副本 $SQL_FILE（SHA $sfile_sha）"
    fi
  else
    if [ -f "$SQL_FILE" ]; then
      local keep_sha; keep_sha=$(sha256sum "$SQL_FILE" | awk '{print $1}')
      log "流程未成功（FINAL_STATUS=$FINAL_STATUS）：保留 SQL 供调查 -> $SQL_FILE（SHA $keep_sha）"
    fi
  fi
  if [ -n "${MYSQL_PWD:-}" ]; then unset MYSQL_PWD; log "MYSQL_PWD 已 unset"; fi
  # 清理日志中可能的凭据残留
  if [ -n "${DB_PASS:-}" ]; then
    sed -i 's/'"$DB_PASS"'/***/g' "$RESULT_LOG" "$VERIFY_OUT" "$SQLOUT" 2>/dev/null || true
  fi
  log "FINAL_STATUS=$FINAL_STATUS"
  log "结果日志: $RESULT_LOG"
  exit "$FINAL_STATUS"
}
on_signal() {
  log "收到信号 $1，进入清理"
  exit 1
}
trap cleanup EXIT
trap 'on_signal INT' INT
trap 'on_signal TERM' TERM
trap 'on_signal HUP' HUP

# ==================== 主流程（V4 顺序） ====================
# 第 1 步：DB 连接（trap 已注册）
db_conn || { log "FATAL: 无法获取 DB 连接，中止"; exit 1; }

# 第 2 步：停后端并确认进程/端口已停
if ! stop_backend; then
  log "=== 停后端失败，中止（未备份未 UPDATE） ==="
  exit 1
fi

# 第 3-5 步：停写态备份 + SHA/行数校验 + 临时库无 force 恢复验证 + DROP
if ! backup; then
  log "=== 备份/校验失败，中止（trap 将重启后端，不执行 UPDATE） ==="
  exit 1
fi

# 第 5.5 步：最终 SQL 完整性核对（固定 SHA + 非软链 + 所有者/权限 + sudo 可用性）
if ! check_sql_integrity; then
  log "=== 最终 SQL 完整性核对失败，中止（不执行 UPDATE） ==="
  exit 1
fi

# 第 6 步：运行生产 SQL（root socket 一次性执行）
if ! run_sql; then
  log "=== SQL 失败（非零退出，连接关闭 ROLLBACK，数据应未变） ==="
  exit 1
fi

# 第 7 步：验收
if verify; then
  FINAL_STATUS=0
  log "=== 全部成功 ==="
else
  log "=== 已 COMMIT 但验收失败：不自动整表恢复，停止并报告（人工裁决） ==="
  FINAL_STATUS=1
fi

exit 0   # EXIT trap 中 cleanup 以 FINAL_STATUS 决定最终退出码
