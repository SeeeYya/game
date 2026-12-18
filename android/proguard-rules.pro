# Ktor 根据 TypeInfo 查找 kotlinx.serialization 的 serializer()。
# 保留协议的注解、嵌套类关系、序列化入口及直接作为 JSON 值的枚举名。
-keepattributes Signature,InnerClasses,EnclosingMethod,*Annotation*
-keep,allowoptimization @kotlinx.serialization.Serializable class mj.shared.** { *; }
-keep,allowoptimization @kotlinx.serialization.Serializable class mj.rules.api.** { *; }
-keep,allowoptimization class mj.shared.**$$serializer { *; }
-keep,allowoptimization class mj.rules.api.**$$serializer { *; }
-keep,allowoptimization enum mj.shared.** { *; }
-keep,allowoptimization enum mj.rules.api.** { *; }

# Ktor 自带引擎及原子字段规则，JSON 扩展也通过 ServiceLoader 加载。
-keep class * implements io.ktor.serialization.kotlinx.KotlinxSerializationExtensionProvider { *; }
# OkHttp 自带 publicsuffix 和可选 TLS 提供者规则。保留按包名查找的资源类。
-keepnames class okhttp3.internal.publicsuffix.PublicSuffixDatabase
