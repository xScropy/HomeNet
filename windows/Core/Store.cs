using Microsoft.Data.Sqlite;

namespace HomeNet.Core;

/// <summary>Local copy of every linked device's usage.</summary>
public sealed class Store : IDisposable
{
    readonly SqliteConnection _db;
    readonly Lock _lock = new();
    public string DeviceId { get; }
    public event Action? Changed;

    public Store(string path, string deviceName, string deviceKind = "windows")
    {
        _db = new SqliteConnection(new SqliteConnectionStringBuilder { DataSource = path, Pooling = false }.ToString());
        _db.Open();
        Exec("PRAGMA journal_mode=WAL");
        Exec("""
            CREATE TABLE IF NOT EXISTS meta(k TEXT PRIMARY KEY, v TEXT NOT NULL);
            CREATE TABLE IF NOT EXISTS devices(id TEXT PRIMARY KEY, name TEXT NOT NULL, kind TEXT NOT NULL, at INTEGER NOT NULL, hidden INTEGER NOT NULL);
            CREATE TABLE IF NOT EXISTS networks(key TEXT PRIMARY KEY, kind TEXT NOT NULL, name TEXT NOT NULL, at INTEGER NOT NULL);
            CREATE TABLE IF NOT EXISTS prefs(key TEXT PRIMARY KEY, name TEXT, into_key TEXT, hotspot TEXT, at INTEGER NOT NULL);
            CREATE TABLE IF NOT EXISTS usage(device TEXT NOT NULL, network TEXT NOT NULL, hour INTEGER NOT NULL,
                rx INTEGER NOT NULL, tx INTEGER NOT NULL, rev INTEGER NOT NULL, PRIMARY KEY(device, network, hour)) WITHOUT ROWID;
            CREATE TABLE IF NOT EXISTS app_names(app TEXT PRIMARY KEY, name TEXT NOT NULL, at INTEGER NOT NULL);
            CREATE TABLE IF NOT EXISTS apps(device TEXT NOT NULL, network TEXT NOT NULL, app TEXT NOT NULL, day INTEGER NOT NULL,
                rx INTEGER NOT NULL, tx INTEGER NOT NULL, rev INTEGER NOT NULL, PRIMARY KEY(device, network, app, day)) WITHOUT ROWID;
            CREATE INDEX IF NOT EXISTS apps_day ON apps(day);
            CREATE INDEX IF NOT EXISTS apps_rev ON apps(device, rev);
            CREATE INDEX IF NOT EXISTS usage_hour ON usage(hour);
            CREATE INDEX IF NOT EXISTS usage_rev ON usage(device, rev);
            """);
        DeviceId = GetMeta("deviceId") ?? "";
        if (DeviceId == "")
        {
            DeviceId = Guid.NewGuid().ToString("N");
            SetMeta("deviceId", DeviceId);
            Merge([new Device(DeviceId, deviceName, deviceKind, Now())], [], [], []);
        }
    }

    static long Now() => DateTimeOffset.UtcNow.ToUnixTimeMilliseconds();

    public string? GetMeta(string k) => Read("SELECT v FROM meta WHERE k=$0", r => r.GetString(0), k).FirstOrDefault();
    public void SetMeta(string k, string v) { lock (_lock) Exec("INSERT INTO meta VALUES($0,$1) ON CONFLICT(k) DO UPDATE SET v=$1", k, v); }

    public List<Device> Devices() => Read("SELECT id,name,kind,at,hidden FROM devices ORDER BY name",
        r => new Device(r.GetString(0), r.GetString(1), r.GetString(2), r.GetInt64(3), r.GetInt64(4) != 0));
    public List<Network> Networks() => Read("SELECT key,kind,name,at FROM networks",
        r => new Network(r.GetString(0), r.GetString(1), r.GetString(2), r.GetInt64(3)));
    public List<Pref> Prefs() => Read("SELECT key,name,into_key,hotspot,at FROM prefs",
        r => new Pref(r.GetString(0), Str(r, 1), Str(r, 2), Str(r, 3), r.GetInt64(4)));
    static string? Str(SqliteDataReader r, int i) => r.IsDBNull(i) ? null : r.GetString(i);

    public List<UsageRow> Usage(long fromHour, long toHour) => Read(
        "SELECT device,network,hour,rx,tx,rev FROM usage WHERE hour>=$0 AND hour<$1", Row, fromHour, toHour);
    public List<UsageRow> UsageAbove(string device, long rev) => Read(
        "SELECT device,network,hour,rx,tx,rev FROM usage WHERE device=$0 AND rev>$1", Row, device, rev);
    static UsageRow Row(SqliteDataReader r) => new(r.GetString(0), r.GetString(1), r.GetInt64(2), r.GetInt64(3), r.GetInt64(4), r.GetInt64(5));

    public Dictionary<string, long> Have() => Read("SELECT device, MAX(rev) FROM usage GROUP BY device",
        r => (r.GetString(0), r.GetInt64(1))).ToDictionary(x => x.Item1, x => x.Item2);
    public bool ShareApps => GetMeta("set:shareApps") != "0";
    public List<AppName> AppNames() => Read("SELECT app,name,at FROM app_names", Name);
    /// <summary>Without this device's own apps when its owner does not share them.</summary>
    public List<AppName> SharedAppNames() => ShareApps ? AppNames() : Read("SELECT app,name,at FROM app_names WHERE app IN (SELECT app FROM apps WHERE device<>$0)", Name, DeviceId);
    static AppName Name(SqliteDataReader r) => new(r.GetString(0), r.GetString(1), r.GetInt64(2));
    public List<AppRow> Apps(long fromDay, long toDay) => Read("SELECT device,network,app,day,rx,tx,rev FROM apps WHERE day>=$0 AND day<$1", App, fromDay, toDay);
    public List<AppRow> AppsAbove(string device, long rev) => Read("SELECT device,network,app,day,rx,tx,rev FROM apps WHERE device=$0 AND rev>$1", App, device, rev);
    static AppRow App(SqliteDataReader r) => new(r.GetString(0), r.GetString(1), r.GetString(2), r.GetInt64(3), r.GetInt64(4), r.GetInt64(5), r.GetInt64(6));
    public Dictionary<string, long> HaveApps() => Read("SELECT device, MAX(rev) FROM apps GROUP BY device", r => (r.GetString(0), r.GetInt64(1)))
        .Where(x => ShareApps || x.Item1 != DeviceId).ToDictionary(x => x.Item1, x => x.Item2);

    public int SaveOwnApps(IEnumerable<AppName> names, IEnumerable<AppRow> rows)
    {
        var n = 0;
        lock (_lock)
        {
            using var tx = _db.BeginTransaction();
            foreach (var a in names) Exec("INSERT INTO app_names VALUES($0,$1,$2) ON CONFLICT(app) DO UPDATE SET name=$1,at=$2 WHERE name<>$1", a.App, a.Name, Now());
            var rev = long.Parse(GetMeta("rev") ?? "0") + 1;
            foreach (var r in rows)
                n += Exec("""
                    INSERT INTO apps VALUES($0,$1,$2,$3,$4,$5,$6) ON CONFLICT(device,network,app,day)
                    DO UPDATE SET rx=MAX(rx,$4), tx=MAX(tx,$5), rev=$6 WHERE $4>rx OR $5>tx
                    """, DeviceId, r.Network, r.App, r.Day, r.Rx, r.Tx, rev);
            if (n > 0) Exec("INSERT INTO meta VALUES('rev',$0) ON CONFLICT(k) DO UPDATE SET v=$0", rev.ToString());
            tx.Commit();
        }
        if (n > 0) Changed?.Invoke();
        return n;
    }
    public int MergeApps(IEnumerable<AppName> names, IEnumerable<AppRow> rows)
    {
        var n = 0;
        lock (_lock)
        {
            using var tx = _db.BeginTransaction();
            foreach (var a in names) n += Exec("INSERT INTO app_names VALUES($0,$1,$2) ON CONFLICT(app) DO UPDATE SET name=$1,at=$2 WHERE $2>at", a.App, a.Name, a.At);
            foreach (var r in rows)
                if (r.Device != DeviceId)
                    n += Exec("INSERT INTO apps VALUES($0,$1,$2,$3,$4,$5,$6) ON CONFLICT(device,network,app,day) DO UPDATE SET rx=$4,tx=$5,rev=$6 WHERE $6>rev", r.Device, r.Network, r.App, r.Day, r.Rx, r.Tx, r.Rev);
            tx.Commit();
        }
        if (n > 0) Changed?.Invoke();
        return n;
    }

    public long? FirstHour() => Read("SELECT MIN(hour) FROM usage", r => r.IsDBNull(0) ? (long?)null : r.GetInt64(0)).First();

    public void RenameDevice(string id, string name) => EditDevice(id, d => d with { Name = name });
    public void HideDevice(string id, bool hidden) => EditDevice(id, d => d with { Hidden = hidden });
    void EditDevice(string id, Func<Device, Device> f)
    {
        var d = Devices().First(x => x.Id == id);
        Merge([f(d) with { At = Math.Max(Now(), d.At + 1) }], [], [], []);
    }
    public void SetPref(string key, string? name, string? into, string? hotspot)
    {
        var old = Prefs().FirstOrDefault(p => p.Key == key)?.At ?? 0;
        Merge([], [], [new Pref(key, name, into, hotspot, Math.Max(Now(), old + 1))], []);
    }

    /// <summary>
    /// Saves this device's own readings. System counters for an hour only grow, so a smaller reading means the
    /// system has started to drop that hour: the stored value stays.
    /// </summary>
    public int SaveOwn(IEnumerable<Network> networks, IEnumerable<UsageRow> rows)
    {
        var n = 0;
        lock (_lock)
        {
            using var tx = _db.BeginTransaction();
            foreach (var w in networks)
                Exec("INSERT INTO networks VALUES($0,$1,$2,$3) ON CONFLICT(key) DO UPDATE SET kind=$1,name=$2,at=$3 WHERE kind<>$1 OR name<>$2", w.Key, w.Kind, w.Name, w.At);
            var rev = long.Parse(GetMeta("rev") ?? "0") + 1;
            foreach (var u in rows)
                n += Exec("""
                    INSERT INTO usage VALUES($0,$1,$2,$3,$4,$5) ON CONFLICT(device,network,hour)
                    DO UPDATE SET rx=MAX(rx,$3), tx=MAX(tx,$4), rev=$5 WHERE $3>rx OR $4>tx
                    """, DeviceId, u.Network, u.Hour, u.Rx, u.Tx, rev);
            if (n > 0) Exec("INSERT INTO meta VALUES('rev',$0) ON CONFLICT(k) DO UPDATE SET v=$0", rev.ToString());
            tx.Commit();
        }
        if (n > 0) Changed?.Invoke();
        return n;
    }

    /// <summary>Merges rows from a peer. Rows claiming to be ours are ignored: only we write them.</summary>
    public int Merge(IEnumerable<Device> devices, IEnumerable<Network> networks, IEnumerable<Pref> prefs, IEnumerable<UsageRow> usage)
    {
        var n = 0;
        lock (_lock)
        {
            using var tx = _db.BeginTransaction();
            foreach (var d in devices)
                n += Exec("INSERT INTO devices VALUES($0,$1,$2,$3,$4) ON CONFLICT(id) DO UPDATE SET name=$1,kind=$2,at=$3,hidden=$4 WHERE $3>at", d.Id, d.Name, d.Kind, d.At, d.Hidden ? 1 : 0);
            foreach (var w in networks)
                n += Exec("INSERT INTO networks VALUES($0,$1,$2,$3) ON CONFLICT(key) DO UPDATE SET kind=$1,name=$2,at=$3 WHERE $3>at", w.Key, w.Kind, w.Name, w.At);
            foreach (var p in prefs)
                n += Exec("INSERT INTO prefs VALUES($0,$1,$2,$3,$4) ON CONFLICT(key) DO UPDATE SET name=$1,into_key=$2,hotspot=$3,at=$4 WHERE $4>at", p.Key, p.Name, p.Into, p.Hotspot, p.At);
            foreach (var u in usage)
                if (u.Device != DeviceId)
                    n += Exec("INSERT INTO usage VALUES($0,$1,$2,$3,$4,$5) ON CONFLICT(device,network,hour) DO UPDATE SET rx=$3,tx=$4,rev=$5 WHERE $5>rev", u.Device, u.Network, u.Hour, u.Rx, u.Tx, u.Rev);
            tx.Commit();
        }
        if (n > 0) Changed?.Invoke();
        return n;
    }

    public sealed record Peer(string Id, string Address, DateTimeOffset Last);
    /// <summary>When each device last synced with this one, and where it was. Not part of what is synced.</summary>
    public List<Peer> Peers() => [.. Read("SELECT k,v FROM meta WHERE k LIKE 'peer:%'", r => (r.GetString(0)[5..], r.GetString(1).Split('|')))
        .Select(x => new Peer(x.Item1, x.Item2[1], DateTimeOffset.FromUnixTimeMilliseconds(long.Parse(x.Item2[0]))))];
    public void NotePeer(string id, string? address) =>
        SetMeta("peer:" + id, $"{Now()}|{address ?? Peers().FirstOrDefault(p => p.Id == id)?.Address}");

    /// <summary>Leaves the household: keeps this device's own history, drops everyone else's.</summary>
    public void ForgetOthers()
    {
        lock (_lock)
        {
            using var tx = _db.BeginTransaction();
            Exec("DELETE FROM usage WHERE device<>$0", DeviceId);
            Exec("DELETE FROM apps WHERE device<>$0", DeviceId);
            Exec("DELETE FROM app_names WHERE app NOT IN (SELECT app FROM apps)");
            Exec("DELETE FROM devices WHERE id<>$0", DeviceId);
            Exec("DELETE FROM networks WHERE key NOT IN (SELECT network FROM usage)");
            Exec("DELETE FROM meta WHERE k LIKE 'peer:%'");
            tx.Commit();
        }
        Changed?.Invoke();
    }

    int Exec(string sql, params object?[] args) { using var c = Cmd(sql, args); return c.ExecuteNonQuery(); }
    List<T> Read<T>(string sql, Func<SqliteDataReader, T> map, params object?[] args)
    {
        lock (_lock)
        {
            using var c = Cmd(sql, args);
            using var r = c.ExecuteReader();
            var list = new List<T>();
            while (r.Read()) list.Add(map(r));
            return list;
        }
    }
    SqliteCommand Cmd(string sql, object?[] args)
    {
        var c = _db.CreateCommand();
        c.CommandText = sql;
        for (var i = 0; i < args.Length; i++) c.Parameters.AddWithValue("$" + i, args[i] ?? DBNull.Value);
        return c;
    }
    public void Dispose() => _db.Dispose();
}
