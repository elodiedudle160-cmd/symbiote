# Symbiote 浮层卡片

手机上的常驻浮层：本地端口 8767 收一条 JSON，屏幕上方浮出一张卡，可拖动、几秒淡出、不切 App。

## 怎么编译（GitHub Actions，无需电脑）

1. 手机浏览器打开 github.com，注册/登录，右上角 + → New repository，名字随意（如 `symbiote`），选 Private 也行，Create。
2. 把本文件夹全部文件传上去（Add file → Upload files；或明天让 Termux 用 git 推）。
3. 进仓库 → Actions 标签 → 左边 `build` → 右边 `Run workflow`。
4. 等约 4 分钟 → 点进这次运行 → 页面底部 Artifacts 下载 `symbiote-debug`（zip，里面有 app-debug.apk）。
5. 解压装 APK（允许"未知来源"）。

## 装完怎么用

1. 打开 Symbiote → 点「1 给悬浮窗权限」→ 打开开关。
2. 点「2 启动服务」→ 通知栏出现"共生体在跑"。
3. 点「3 试一张卡」→ 屏幕上方应当浮出一张橙色边框的卡。

## 从 Termux 发消息

```sh
sh ~/overlay/send.sh "该睡了" annoyed
sh ~/overlay/send.sh "别刷了" angry
sh ~/overlay/send.sh "在" calm
```

## 接口

POST http://127.0.0.1:8767/say
```json
{"text":"内容","mood":"calm|annoyed|angry","ms":5000}
```
POST /hide 收起卡片，GET / 探活。

## 已知边界

- 只能本机 127.0.0.1 访问，不对外网开放。
- 卡片是浮层，不是通知，所以不占通知栏、不会被勿扰拦。
- 安卓 13+ 首次要允许通知，否则前台服务起不来。
