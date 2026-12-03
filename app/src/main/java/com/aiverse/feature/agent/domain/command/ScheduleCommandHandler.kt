package com.aiverse.feature.agent.domain.command

import com.aiverse.R
import javax.inject.Inject

/**
 * /schedule —— 管理定时任务（#318 P1）。
 *
 * - `/schedule list`：列出当前任务；
 * - `/schedule create <名称> | <触发表达式> | <执行指令>`：新建定时任务；
 * - `/schedule enable <id>` / `/schedule disable <id>`：启停；
 * - `/schedule delete <id>`：删除任务。
 */
class ScheduleCommandHandler @Inject constructor() : ActionCommandHandler {
    override val name = NAME
    override val descriptionRes = R.string.slash_command_schedule_desc
    override val acceptsArgs = true

    override fun execute(context: SlashCommandContext, args: String) {
        context.manageScheduledTask(args)
    }

    companion object {
        /** 命令名唯一真源：菜单过滤等场景按此比对，避免散落字符串字面量。 */
        const val NAME = "schedule"
    }
}
