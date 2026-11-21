package androidx.room
annotation class ColumnInfo(val name: String = "", val defaultValue: String = "")
annotation class Entity(val tableName: String = "", val indices: Array<Index> = [])
annotation class Index(val value: Array<String>)
annotation class PrimaryKey
