# TVBox X3

本分支针对 2018 年款坚果 X3 4K 投影仪优化。开发前请查看[目标设备参数、播放策略与真机验收表](docs/JMGO-X3.md)。

当前版本为 **1.1.5**（versionCode 7）。交接请先读[版本变更和回归步骤](docs/JMGO-X3.md#115-开发交接)，再看[性能日志](docs/X3-logs.md)和[配置工程的交接文档](https://github.com/jxzy999/TVBoxOS-Config/blob/feature/video-discovery/HANDOFF.md)。

## JSON 接口示例

    //searchable:搜索开关	        0:关闭 1:启用
    //filterable:首页可选	        0:否 1:是
    //playerType:播放器类型	        0:系统 1:IJK 2:EXO
    //采集接口类型		        0:xml 1:json 3:jar 4:remote
    //parses解析类型		        0:嗅探,自带播放器 1:解析,返回直链
    //直播参数说明                   ua:用户自定义ua epg:节目网址 logo:台标网址
    
    {
	"spider": "./your.jar",
	"wallpaper": "./api/img",
	"sites": [],
	"parses": [],
	"hosts": [
		"cache.ott.ystenlive.itv.cmvideo.cn=base-v4-free-mghy.e.cdn.chinamobile.com",
		"cache.ott.bestlive.itv.cmvideo.cn=ip"
	],
	"lives": [],
	"rules": [],
	"doh": [
		{
			"name": "騰訊",
			"url": "https://doh.pub/dns-query"
		},
		{
			"name": "阿里",
			"url": "https://dns.alidns.com/dns-query"
		},
		{
			"name": "360",
			"url": "https://doh.360.cn/dns-query"
		}
	]
    }
