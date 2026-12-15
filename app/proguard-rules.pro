# Keep Apache POI, XMLBeans, and Aalto XML classes
-keep class org.apache.poi.** { *; }
-keep class org.apache.xmlbeans.** { *; }
-keep class com.fasterxml.aalto.** { *; }
-keep class javax.xml.stream.** { *; }
-dontwarn org.apache.poi.**
-dontwarn org.apache.xmlbeans.**
-dontwarn com.fasterxml.aalto.**
-dontwarn org.apache.logging.log4j.**
