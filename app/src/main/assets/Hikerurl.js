/**
 * @name 海阔url点击事件生成工具
 * @Author LoyDgIk
 * @version 2
 *
 * 以 3.x 的 v2 版本为基线（`$` 的调用形态是 `$(url, 规则/头对象)` + `.param(…)`，
 * 现有规则全是这么写的，换成 8.83 的 v6 会把 `$(url).param(a).rule(fn)` 这类用法直接弄坏），
 * 只把 8.83 的 Hikerurl.js v6 里多出来的方法按 v2 的形态补齐：
 * image / input / confirm / select / x5Lazy / webLazy / b64，以及 $.type、$.stringify、$.hiker、$.log。
 * rule/lazyRule 默认仍产出明文脚本（v6 的 base64 只是 `.b64()` 打开后的可选行为）。
 */
;(function (window) {
    "use strict";
    var [emptyUrl, lazyRule, rule, x5] = ["hiker://empty", "@lazyRule=", "@rule=", "x5WebView://"];
    var head = {
        input: "input://",
        confirm: "confirm://",
        x5Lazy: "x5Rule://",
        webLazy: "webRule://",
        select: "select://"
    };

    function Hikerurl(url, rule, p3, p4) {
        this.url = url == "" ? "" : (url || emptyUrl);
        this.ruleOrdinary = rule || "";
        this.param3 = p3;
        this.param4 = p4;
        this.isbase64 = false;
    }

    function HikerurlC(url, rule, p3, p4) {
        return new Hikerurl(url, rule, p3, p4);
    }

    function toStringFun(fun, arg) {
        arg = Array.isArray(arg) ? arg : Array.prototype.slice.call(arg, 1);
        var args = arg.map(item => {
            if (typeof (item) == "function" || item === undefined || item === null) {
                return String(item);
            } else {
                return JSON.stringify(item);
            }
        });
        return "(" + fun + ")(" + args.join(",") + ")";
    }

    /** 8.83 v6 的 `.b64()`：把脚本转成 `eval(base64Decode("…"))`，默认不开，保持明文输出。 */
    function base64Func(tg, funcStr) {
        if (!tg.isbase64) return funcStr;
        var q = tg.base64quote || "\"";
        return "eval(base64Decode(" + q + base64Encode(funcStr) + q + "));";
    }

    var $ = HikerurlC;

    //静态方法
    $.toString = function (fun) {
        return toStringFun(fun, arguments);
    };
    /** 8.83 v6 新增：轻量类型判定，image/select 里判断参数是对象还是数组。 */
    $.type = function (o) {
        if (o === null) return "null";
        if (o === undefined) return "undefined";
        if (Array.isArray(o)) return "array";
        if (o instanceof Date) return "date";
        if (typeof o === "object" && o !== null && o.toString && /^\/.*\/[gimsuy]*$/.test(String(o))) return "regexp";
        return typeof o;
    };
    /** 8.83 v6 新增：把参数拼进脚本时用，函数/undefined 走 String，其余走 JSON。 */
    $.stringify = function (o) {
        try {
            if (typeof o === "function") return String(o);
            if (o === undefined) return "undefined";
            return JSON.stringify(o);
        } catch (e) {
            return String(o);
        }
    };
    $.log = function () {
        try {
            log(Array.prototype.map.call(arguments, $.stringify).join(" "));
        } catch (e) {
        }
    };
    /**
     * 8.83 v6 新增：把宿主页面变量挂成一个对象，v6 的 image 会写 `$.hiker.MY_TITLE`。
     * 用 getter 延迟取值：本段脚本跑在页面变量赋值之前，直接取值会拿到 undefined。
     */
    Object.defineProperty($, "hiker", {
        enumerable: true,
        configurable: true,
        get: function () {
            return {
                MY_RULE: typeof MY_RULE !== "undefined" ? MY_RULE : undefined,
                MY_URL: typeof MY_URL !== "undefined" ? MY_URL : undefined,
                MY_PARAMS: typeof MY_PARAMS !== "undefined" ? MY_PARAMS : undefined,
                MY_PAGE: typeof MY_PAGE !== "undefined" ? MY_PAGE : undefined
            };
        }
    });

    var fn = {
        toStringFun: toStringFun,
        constructor: HikerurlC,
        param: function () {
            this.parameter = Array.prototype.slice.call(arguments);
            return this;
        },
        b64: function (quote) {
            this.base64quote = quote || "\"";
            this.isbase64 = !this.isbase64;
            return this;
        },
        rule: function (fun) {
            return this.url + rule + (this.ruleOrdinary || "js:" + base64Func(this, toStringFun(fun, this.parameter || arguments)));
        },
        lazyRule: function (fun) {
            return this.url + lazyRule + this.ruleOrdinary + ".js:" + base64Func(this, toStringFun(fun, this.parameter || arguments));
        },
        x5Rule: function (fun) {
            return (this.url == "" ? "" : x5) + "javascript:var input=" + JSON.stringify(this.url) + ";" + toStringFun(fun, this.parameter || arguments);
        },
        /**
         * 封面/图片：`$(url, {headers}).image(fn)` 或 `$({headers}, url).image(fn)`。
         * 空地址（`$()`）折叠成空串，否则会拼出 `hiker://empty@js=…` 这种垃圾图地址。
         */
        image: function (fun) {
            var base = (this.url === emptyUrl ? "" : this.url) || "";
            var result = base;
            var hdr = this.ruleOrdinary;
            if (hdr && typeof hdr === "object") {
                result += "@headers=" + JSON.stringify(hdr);
            } else if (typeof this.url === "object" && this.url) {
                result = "@headers=" + JSON.stringify(this.url);
            }
            if (typeof fun === "function") {
                var title = "undefined";
                try {
                    title = $.stringify($.hiker && $.hiker.MY_RULE ? $.hiker.MY_RULE.title : undefined);
                } catch (e) {
                }
                result += "@js=$.hiker.MY_TITLE = " + title + ";" + toStringFun(fun, this.parameter || arguments);
            }
            return result;
        },
        /** 输入框：`$(默认值, 提示).input(fn)`，脚本里用 `input` 取用户输入。 */
        input: function (fun) {
            return head.input + JSON.stringify({
                value: this.url === emptyUrl ? "" : this.url,
                hint: this.ruleOrdinary || "",
                js: toStringFun(fun, this.parameter || arguments)
            });
        },
        /** 确认框：`$(提示文字).confirm(fn)`。 */
        confirm: function (fun) {
            return head.confirm + this.url + ".js:" + base64Func(this, toStringFun(fun, this.parameter || arguments));
        },
        /** 下拉选择：`$(选项数组, 列数, 标题, 选中下标).select(fn)`，脚本里用 `input` 取选中的值。 */
        select: function (fun) {
            return head.select + JSON.stringify({
                title: this.param3,
                selectedIndex: this.param4,
                options: Array.isArray(this.url) ? this.url : (Array.isArray(this.ruleOrdinary) ? this.ruleOrdinary : []),
                col: typeof this.ruleOrdinary === "number" ? this.ruleOrdinary : 3,
                js: toStringFun(fun, this.parameter || arguments)
            });
        },
        /** X5 嗅探：`x5Rule://链接@脚本`。 */
        x5Lazy: function (fun) {
            return head.x5Lazy + this.url + "@" + toStringFun(fun, this.parameter || arguments);
        },
        /** Webkit 嗅探：`webRule://链接@脚本`。 */
        webLazy: function (fun) {
            return head.webLazy + this.url + "@" + toStringFun(fun, this.parameter || arguments);
        }
    };
    $.fn = fn;
    Hikerurl.prototype = HikerurlC.prototype = fn;
    if (typeof (window.$) === "undefined") {
        //对外接口
        window.$ = $;
    }
})(this);
