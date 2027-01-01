# NovaBox 发版说明模板

每次发布 GitHub Release 时，说明首行固定放下面这句，再接版本内容。目的是把下载统一引导到本仓库 Releases，并说明免费。

> 下载请前往本仓库 GitHub Releases：https://github.com/YangG93/novabox/releases （完全免费；收费的都是二开冒充，请勿付费）。

## 模板正文

```markdown
> 下载请前往本仓库 GitHub Releases：https://github.com/YangG93/novabox/releases （完全免费；收费的都是二开冒充，请勿付费）。

## NovaBox <平台> <版本号>

### 更新内容
- <逐条写本版变更>

### 校验
- 文件：<文件名>
- SHA-256：<校验值>
```

注：iOS / macOS 的 Release 说明目前由 .github/workflows 里的发布工作流自动生成；改自动生成文案需要改工作流文件，本模板先供手动发版与其它平台套用，工作流侧的首行引导待单独处理。
