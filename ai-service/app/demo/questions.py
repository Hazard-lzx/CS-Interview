"""内置题库与组卷

Demo 演示时替代 Java 侧 question 服务：不再从题库表查题，而是用一份写死的
小题库按岗位/难度挑题，组成一场面试的卷子。

组出的卷子要满足面试图的两点约定：
- 每道题带 questionId/title/type/kpId，coding 题 type=3 且带 content/sampleCases
- bagu 题带 keyPoints（分号分隔的标准答案要点），供评分官锚定打分
"""
import random

# ---------------- 元信息（前端下拉框用） ----------------

POSITIONS = [
    {"value": "backend", "label": "Java 后端"},
    {"value": "frontend", "label": "前端"},
    {"value": "general", "label": "计算机基础"},
]

INTERVIEW_TYPES = [
    {"value": "technical", "label": "技术综合"},
    {"value": "bagu", "label": "八股专题"},
    {"value": "project", "label": "项目深挖"},
    {"value": "hr", "label": "HR 面"},
]

DIFFICULTIES = [
    {"value": 1, "label": "校招初面"},
    {"value": 2, "label": "社招一面"},
    {"value": 3, "label": "资深二面"},
]

# ---------------- 题库 ----------------
# type: bagu 八股 / project 项目追问；coding 题单独放在 _CODING_BANK
_BAGU_BANK: list[dict] = [
    {
        "questionId": 1, "kpId": 11, "difficulty": 2, "positions": ["backend"],
        "title": "MySQL 的 InnoDB 为什么用 B+ 树做索引，而不是 B 树或哈希表",
        "keyPoints": "B+树矮胖减少磁盘IO;叶子节点串成链表适合范围查询;非叶子只存键不存数据;哈希表不支持范围查询",
    },
    {
        "questionId": 2, "kpId": 12, "difficulty": 2, "positions": ["backend"],
        "title": "讲讲 MySQL 的事务隔离级别，以及 MVCC 是怎么实现可重复读的",
        "keyPoints": "四种隔离级别与对应问题;undo log 版本链;ReadView 可见性判断;快照读与当前读",
    },
    {
        "questionId": 3, "kpId": 13, "difficulty": 2, "positions": ["backend"],
        "title": "Redis 缓存穿透、击穿、雪崩分别是什么，你线上怎么处理",
        "keyPoints": "穿透是查不存在的数据用布隆过滤器或空值缓存;击穿是热点 key 失效用互斥锁或逻辑过期;雪崩是大量同时失效用随机过期时间加多级缓存",
    },
    {
        "questionId": 4, "kpId": 14, "difficulty": 1, "positions": ["backend"],
        "title": "HashMap 的扩容机制是怎样的，为什么容量必须是 2 的幂",
        "keyPoints": "负载因子 0.75 触发扩容;扩容为两倍并重新分配;2 的幂让取模变成 n-1 位与运算;JDK8 尾插避免成环",
    },
    {
        "questionId": 5, "kpId": 15, "difficulty": 2, "positions": ["backend"],
        "title": "线程池的核心参数有哪些，一个任务提交后是怎么流转的",
        "keyPoints": "核心线程数/最大线程数/队列/拒绝策略/空闲存活;先核心再排队最后扩容;四种拒绝策略",
    },
    {
        "questionId": 6, "kpId": 16, "difficulty": 3, "positions": ["backend"],
        "title": "JVM 的内存区域怎么划分，一次 Young GC 和 Full GC 分别发生了什么",
        "keyPoints": "堆/方法区/虚拟机栈/本地方法栈/程序计数器;Eden 与 Survivor 复制;晋升老年代;Full GC 触发条件与停顿",
    },
    {
        "questionId": 7, "kpId": 17, "difficulty": 3, "positions": ["backend"],
        "title": "Spring 怎么解决循环依赖的，三级缓存各自的作用是什么",
        "keyPoints": "单例 bean 的 setter 注入循环;一级成品二级半成品三级工厂;为什么要第三级缓存 AOP 代理;构造器注入无法解决",
    },
    {
        "questionId": 8, "kpId": 18, "difficulty": 3, "positions": ["backend"],
        "title": "分布式锁你会怎么实现，用 Redis 做锁有哪些坑",
        "keyPoints": "SETNX 加过期时间;value 存唯一标识防误删;看门狗续期;主从切换丢锁;Redlock 争议",
    },
    {
        "questionId": 9, "kpId": 19, "difficulty": 2, "positions": ["backend", "general"],
        "title": "消息队列怎么保证消息不丢，消费端重复消费怎么处理",
        "keyPoints": "生产端确认机制;broker 持久化;消费端手动提交;幂等靠业务唯一键",
    },
    {
        "questionId": 21, "kpId": 31, "difficulty": 2, "positions": ["frontend"],
        "title": "Vue3 的响应式原理和 Vue2 有什么区别",
        "keyPoints": "Proxy 代理整个对象;依赖收集 track 与触发 trigger;Vue2 用 defineProperty 无法监听新增属性和数组下标",
    },
    {
        "questionId": 22, "kpId": 32, "difficulty": 2, "positions": ["frontend"],
        "title": "虚拟 DOM 到底解决了什么问题，diff 算法的关键策略是什么",
        "keyPoints": "减少真实 DOM 操作;同层比较;key 的作用;双端比较或最长递增子序列",
    },
    {
        "questionId": 23, "kpId": 33, "difficulty": 1, "positions": ["frontend", "general"],
        "title": "说说浏览器的事件循环，宏任务和微任务是怎么调度的",
        "keyPoints": "调用栈清空后先清微任务队列;宏任务包括定时器和事件回调;Promise.then 是微任务;渲染时机",
    },
    {
        "questionId": 24, "kpId": 34, "difficulty": 2, "positions": ["frontend"],
        "title": "HTTP 缓存有哪几层，强缓存和协商缓存怎么配合",
        "keyPoints": "Cache-Control 与 Expires;ETag 与 Last-Modified;304 流程;指纹文件名做长期缓存",
    },
    {
        "questionId": 25, "kpId": 35, "difficulty": 2, "positions": ["frontend"],
        "title": "跨域是怎么产生的，CORS 的预检请求在什么情况下触发",
        "keyPoints": "同源策略三要素;简单请求与预检;Access-Control-Allow-Origin;带 Cookie 需要 credentials",
    },
    {
        "questionId": 26, "kpId": 36, "difficulty": 3, "positions": ["frontend"],
        "title": "首屏加载慢你会从哪些方面优化",
        "keyPoints": "路由懒加载与代码分割;资源压缩与 CDN;关键 CSS 内联;图片懒加载与预加载;SSR 或骨架屏",
    },
    {
        "questionId": 41, "kpId": 51, "difficulty": 1, "positions": ["general", "backend", "frontend"],
        "title": "TCP 三次握手为什么不是两次，四次挥手为什么需要 TIME_WAIT",
        "keyPoints": "防止历史连接请求;同步双方序列号;TIME_WAIT 保证最后 ACK 到达并让旧报文消失",
    },
    {
        "questionId": 42, "kpId": 52, "difficulty": 1, "positions": ["general", "backend"],
        "title": "进程和线程的区别是什么，协程又解决了什么问题",
        "keyPoints": "资源分配与调度单位;地址空间共享;上下文切换开销;协程用户态调度",
    },
    {
        "questionId": 43, "kpId": 53, "difficulty": 2, "positions": ["general", "backend"],
        "title": "死锁的四个必要条件是什么，实际工程里怎么避免",
        "keyPoints": "互斥/占有并等待/不可抢占/循环等待;破坏任一条件;按序加锁;超时重试",
    },
    {
        "questionId": 44, "kpId": 54, "difficulty": 2, "positions": ["general"],
        "title": "哈希表和红黑树各自适合什么场景，Java 里为什么两者会共存",
        "keyPoints": "O(1) 与 O(logn);哈希冲突退化;HashMap 树化阈值 8 与退化 6;有序性需求",
    },
]

# 算法题：type=3，content/sampleCases 会进提问官的题目陈述
_CODING_BANK: list[dict] = [
    {
        "questionId": 901, "kpId": 91, "type": 3, "difficulty": 1,
        "positions": ["backend", "frontend", "general"],
        "title": "两数之和",
        "content": "给定一个整数数组 nums 和一个整数目标值 target，请找出数组中和为目标值的两个整数，返回它们的下标。假设每种输入只会对应一个答案，且不能重复使用同一个元素。",
        "sampleCases": "输入: nums = [2,7,11,15], target = 9\n输出: [0,1]\n\n输入: nums = [3,2,4], target = 6\n输出: [1,2]",
        "languages": ["java", "python3", "javascript"],
        "timeLimitMs": 2000, "memLimitKb": 262144,
    },
    {
        "questionId": 902, "kpId": 92, "type": 3, "difficulty": 2,
        "positions": ["backend", "frontend", "general"],
        "title": "反转链表",
        "content": "给你单链表的头节点 head，请你反转链表并返回反转后的链表。要求原地修改指针，不新建链表。",
        "sampleCases": "输入: head = [1,2,3,4,5]\n输出: [5,4,3,2,1]\n\n输入: head = []\n输出: []",
        "languages": ["java", "python3", "javascript"],
        "timeLimitMs": 2000, "memLimitKb": 262144,
    },
    {
        "questionId": 903, "kpId": 93, "type": 3, "difficulty": 3,
        "positions": ["backend", "general"],
        "title": "无重复字符的最长子串",
        "content": "给定一个字符串 s，请你找出其中不含重复字符的最长子串的长度。",
        "sampleCases": "输入: s = \"abcabcbb\"\n输出: 3（最长子串为 \"abc\"）\n\n输入: s = \"bbbbb\"\n输出: 1",
        "languages": ["java", "python3", "javascript"],
        "timeLimitMs": 2000, "memLimitKb": 262144,
    },
]

# 项目深挖：Demo 没有简历，用通用追问方向充当虚拟题队列
_PROJECT_BANK: list[dict] = [
    {
        "questionId": 501, "kpId": 501, "difficulty": 2, "positions": ["backend", "frontend", "general"],
        "title": "介绍你最近一个项目的整体架构，以及你在其中负责的部分",
        "keyPoints": "业务背景;技术选型理由;模块划分;个人职责边界",
    },
    {
        "questionId": 502, "kpId": 502, "difficulty": 2, "positions": ["backend", "frontend", "general"],
        "title": "这个项目里遇到过最难的技术问题是什么，怎么定位和解决的",
        "keyPoints": "问题现象;排查路径;根因;最终方案与验证",
    },
    {
        "questionId": 503, "kpId": 503, "difficulty": 3, "positions": ["backend", "frontend", "general"],
        "title": "如果流量涨十倍，你的项目哪些地方会先扛不住，你会怎么改造",
        "keyPoints": "瓶颈定位;缓存与异步;水平扩展;数据一致性",
    },
    {
        "questionId": 504, "kpId": 504, "difficulty": 3, "positions": ["backend", "frontend", "general"],
        "title": "这个项目重来一次，你会在哪些地方做不同的选择",
        "keyPoints": "技术债反思;架构权衡;工程规范;可观测性",
    },
]

_HR_BANK: list[dict] = [
    {
        "questionId": 601, "kpId": 601, "difficulty": 1, "positions": ["backend", "frontend", "general"],
        "title": "简单做个自我介绍，说说你最想在下一份工作里获得什么",
        "keyPoints": "经历主线;技能强项;求职动机;与岗位匹配度",
    },
    {
        "questionId": 602, "kpId": 602, "difficulty": 2, "positions": ["backend", "frontend", "general"],
        "title": "讲一个你和同事有分歧最后推进下去的例子",
        "keyPoints": "冲突背景;沟通方式;以数据或方案说服;结果",
    },
    {
        "questionId": 603, "kpId": 603, "difficulty": 2, "positions": ["backend", "frontend", "general"],
        "title": "你怎么安排学习和技术成长，最近在学什么",
        "keyPoints": "学习方法;知识体系;最近产出;与岗位关联",
    },
]


def _normalize(q: dict) -> dict:
    """补齐面试图需要的字段（type 缺省为 bagu），并剔除内部用的筛选字段"""
    item = {k: v for k, v in q.items() if k not in ("difficulty", "positions")}
    item.setdefault("type", "bagu")
    return item


def _pick(pool: list[dict], position: str, difficulty: int, count: int) -> list[dict]:
    """从题库挑题：先按岗位过滤，再按难度接近度分档，档内随机可保证每场卷子不同"""
    candidates = [q for q in pool if position in q.get("positions", []) or "general" in q.get("positions", [])]
    if not candidates:
        candidates = list(pool)
    # 难度差距小的优先，同档打散
    candidates.sort(key=lambda q: abs(int(q.get("difficulty", 2)) - difficulty) + random.random() * 0.9)
    return candidates[:count]


def build_paper(position: str, interview_type: str, difficulty: int,
                count: int = 5, coding_enabled: bool = True) -> list[dict]:
    """组一份卷子。

    technical/bagu → 八股为主，末尾追加一道算法题（coding_enabled 时）
    project        → 项目追问方向
    hr             → 行为面问题
    """
    count = max(1, min(int(count or 5), 8))

    if interview_type == "project":
        picked = _pick(_PROJECT_BANK, position, difficulty, count)
        return [_normalize(q) for q in picked]

    if interview_type == "hr":
        picked = _pick(_HR_BANK, position, difficulty, count)
        return [_normalize(q) for q in picked]

    # technical / bagu：留一个位置给算法题
    bagu_count = count - 1 if coding_enabled and count > 1 else count
    picked = _pick(_BAGU_BANK, position, difficulty, bagu_count)
    paper = [_normalize(q) for q in picked]

    if coding_enabled and count > 1:
        coding = _pick(_CODING_BANK, position, difficulty, 1)
        paper.extend(_normalize(q) for q in coding)

    return paper
