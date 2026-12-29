# hiker-core 混淆规则（随 AAR 传递给 app 模块）

# fastjson 1.2.83 内置了若干可选 codec（awt / joda / moneta / springfox），
# 这些类在 Android 上本来就不存在，R8 全模式会因此报 Missing classes，
# 这里统一放行，运行期不会走到这些分支。
-dontwarn com.alibaba.fastjson.**
-dontwarn java.awt.**
-dontwarn org.joda.**
-dontwarn org.javamoney.**
-dontwarn springfox.**

# 引擎整体保留：JSEngine 的方法名和注解在运行期通过反射枚举出来
# （getAllFunctions 遍历 declaredMethods 生成 JS 函数名，@JSAnnotation/@Parameter 靠反射读），
# 规则模型则被 fastjson 反射反序列化，字段名一旦被裁掉规则就直接失效。
-keep class com.fongmi.hiker.** { *; }
-keep class com.alibaba.fastjson.** { *; }
