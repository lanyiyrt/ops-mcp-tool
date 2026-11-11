#!/bin/bash

# ==================== 配置区域 ====================

# 脚本所在目录
BASE_DIR=$(cd "$(dirname "$0")" && pwd)

# Jar 文件名称
JAR_NAME="mcpserver-0.0.1-SNAPSHOT.jar"

# Jar 完整路径
JAR_PATH="${BASE_DIR}/${JAR_NAME}"

# PID 文件
PID_FILE="${BASE_DIR}/app.pid"

# 日志文件
LOG_FILE="${BASE_DIR}/app.log"

# JVM 参数
JAVA_OPTS="-Xms512m -Xmx1024m"

# Spring Boot 参数，可修改端口等
APP_OPTS="--server.port=8080"

# 关闭等待时间，单位：秒
STOP_TIMEOUT=30


# ==================== 公共方法 ====================

get_pid() {
    if [ -f "${PID_FILE}" ]; then
        PID=$(cat "${PID_FILE}")

        if [ -n "${PID}" ] && kill -0 "${PID}" 2>/dev/null; then
            echo "${PID}"
            return 0
        fi

        # PID 文件存在，但进程已经不存在
        rm -f "${PID_FILE}"
    fi

    return 1
}


start() {
    PID=$(get_pid)

    if [ -n "${PID}" ]; then
        echo "${JAR_NAME} 已经在运行，PID=${PID}"
        return 0
    fi

    if [ ! -f "${JAR_PATH}" ]; then
        echo "Jar 文件不存在：${JAR_PATH}"
        return 1
    fi

    echo "正在启动 ${JAR_NAME}..."

    nohup java ${JAVA_OPTS} \
        -jar "${JAR_PATH}" \
        ${APP_OPTS} \
        >> "${LOG_FILE}" 2>&1 &

    PID=$!
    echo "${PID}" > "${PID_FILE}"

    sleep 2

    if kill -0 "${PID}" 2>/dev/null; then
        echo "启动成功，PID=${PID}"
        echo "日志文件：${LOG_FILE}"
    else
        echo "启动失败，请检查日志：${LOG_FILE}"
        rm -f "${PID_FILE}"
        return 1
    fi
}


stop() {
    PID=$(get_pid)

    if [ -z "${PID}" ]; then
        echo "${JAR_NAME} 未运行"
        return 0
    fi

    echo "正在关闭 ${JAR_NAME}，PID=${PID}..."

    # 优雅关闭
    kill "${PID}" 2>/dev/null

    WAIT_TIME=0

    while kill -0 "${PID}" 2>/dev/null; do
        if [ "${WAIT_TIME}" -ge "${STOP_TIMEOUT}" ]; then
            echo "进程未在 ${STOP_TIMEOUT} 秒内退出，执行强制关闭..."
            kill -9 "${PID}" 2>/dev/null
            break
        fi

        sleep 1
        WAIT_TIME=$((WAIT_TIME + 1))
        printf "."
    done

    echo
    rm -f "${PID_FILE}"

    if kill -0 "${PID}" 2>/dev/null; then
        echo "关闭失败，PID=${PID}"
        return 1
    fi

    echo "关闭成功"
}


status() {
    PID=$(get_pid)

    if [ -n "${PID}" ]; then
        echo "${JAR_NAME} 正在运行，PID=${PID}"
    else
        echo "${JAR_NAME} 未运行"
    fi
}


restart() {
    stop

    if [ $? -ne 0 ]; then
        echo "停止失败，取消重新启动"
        return 1
    fi

    sleep 2
    start
}


show_log() {
    if [ ! -f "${LOG_FILE}" ]; then
        echo "日志文件不存在：${LOG_FILE}"
        return 1
    fi

    tail -f "${LOG_FILE}"
}


# ==================== 命令入口 ====================

case "$1" in
    start)
        start
        ;;
    stop)
        stop
        ;;
    restart)
        restart
        ;;
    status)
        status
        ;;
    log)
        show_log
        ;;
    *)
        echo "使用方式：$0 {start|stop|restart|status|log}"
        exit 1
        ;;
esac