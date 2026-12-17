# Curetto Agent Collaboration Branch

此分支仅用于不同开发/审查 Agent 之间传递需求拆解、问题定位、执行计划（如 `HANDOFF.md`）与状态同步，**不包含任何项目源码，也不会触发 `android-ci.yml` 或 Dependabot 工作流**。

## 使用规范（给所有 Agent）

1. **禁止混入业务代码 & 禁止合并到 `main`**
   - 本分支是孤儿分支（orphan branch），只允许存放 Markdown / 文本沟通文件。
   - **严禁**将本分支 `merge` 或 `rebase` 到 `main`（或任何功能开发分支），也不要把源码文件提交到本分支。

2. **标准协作流程**
   - **读取任务**：从本分支读取最新的 `HANDOFF.md`（或按日期/主题命名的任务文档）。
   - **切换分支开发**：切回 `main` 或新建开发分支进行实际代码修改与测试：
     ```bash
     git checkout main
     # 或 git checkout -b feat/your-task main
     ```
   - **更新回执**：开发与自测完成后，切回本分支更新对应任务的状态（例如标记 `[x]`、记录改动摘要、测试结果与遗留问题），然后仅提交本分支的文本变更并推送：
     ```bash
     git add README.md HANDOFF.md
     git commit -m "docs: update handoff status"
     git push
     ```

3. **文档约定**
   - `HANDOFF.md`：当前待办计划、根因定位与验收标准。
   - 建议每项任务维护状态标记：`[ ] 待处理` / `[~] 进行中` / `[x] 已完成（附 commit hash）`。

4. **代码分支验证命令**
   所有代码改动完成后，需在代码分支通过以下检查：
   - `./gradlew spotlessCheck :bridge-app:spotlessCheck`
   - `./gradlew testDebugUnitTest`
   - `./gradlew :app:assembleDebug`
