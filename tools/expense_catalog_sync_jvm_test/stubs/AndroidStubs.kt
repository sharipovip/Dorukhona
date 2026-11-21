package androidx.room
annotation class ColumnInfo(val name: String = "", val defaultValue: String = "")
annotation class Entity(val tableName: String = "", val indices: Array<Index> = [], val primaryKeys: Array<String> = [])
annotation class Index(val value: Array<String>, val unique: Boolean = false)
annotation class PrimaryKey

