package cc.tpys

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * 主页队列批与文件页原地批之间的互斥闸。
 *
 * 两条链路共用进程级资源：
 * - [Compressor] 的 `abortRequested` 是静态标志，每次 `run` 开头都会清零，后开的批次会把前一个
 *   批次的中止请求吞掉，用户点过「停止」的那批会继续跑；
 * - [ImageBridge] 的 native PROGRESS / SKIP / 最近错误码是进程级全局量，并发时互相覆盖，
 *   「跳过当前」会打到另一批次的图片上；
 * - 两边共用一个 [KeepAliveService]（固定通知 id），先结束的一批会把还在跑的那一批的保活服务停掉。
 *
 * 所以任一时刻只允许一个批次在跑；另一入口看到对面在跑时直接提示并拒绝，不启动。
 * 两个标志是 Compose 状态，界面据此即时禁用开始按钮。
 */
object BatchGate {
    /** 主页队列批在跑（MainViewModel.running 的镜像） */
    var homeRunning by mutableStateOf(false)

    /** 文件页原地批在跑（FileBrowserViewModel.running 的镜像） */
    var browserRunning by mutableStateOf(false)
}
