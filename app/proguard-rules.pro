# JNI 入口：类名与方法名都不能被混淆，否则 native 符号对不上
-keep class cc.tpys.ImageBridge { *; }
-keepclasseswithmembernames class * {
    native <methods>;
}

# 保留行号，崩溃栈可读
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
