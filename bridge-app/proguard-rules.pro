# Keep the shared add-on contract models, MCP schema models, and generated serializers.
-keepattributes *Annotation*, Signature, InnerClasses, EnclosingMethod
-keep class app.curetto.addon.api.** { *; }
-keepclassmembers class app.curetto.addon.api.** { *; }
-keep class app.curetto.addons.mcpbridge.mcp.McpModels* { *; }
-keep class app.curetto.addons.mcpbridge.mcp.JsonRpc* { *; }
-keep class app.curetto.addons.mcpbridge.mcp.Mcp* { *; }
-keep class app.curetto.addons.mcpbridge.mcp.** { *; }
-keepclassmembers class app.curetto.addons.mcpbridge.mcp.** { *; }
-keep,allowobfuscation,allowshrinking class kotlinx.serialization.** { *; }
