using System.Buffers.Binary;
using System.Security.Cryptography;
using Kestrel.Netplay;

// One player for SessionTest: "host" or "join <code>", with the lobby in KESTREL_LOBBY. Prints the room's code, and every
// 100 frames how the game stands.

namespace Kestrel.Models
{
    public static class Log { public static void Write(string text) => Console.WriteLine("log " + text); }
}

internal static class Program
{
    private static async Task Main(string[] arguments)
    {
        NetplaySession session;
        var game = new TestGame(arguments[0] == "join");
        if (arguments[0] == "host")
        {
            var options = new Dictionary<string, string> { ["mgba_idle_optimization"] = "Remove Known" };
            // "host ps1": a console checked by memory (message 21).
            var described = arguments.Length > 1 && arguments[1] == "ps1"
                ? new NetplayGame("Test", "ps1", "ab", "crc:00000001:4", 4, "pcsx_rearmed_libretro", new Dictionary<string, string>())
                : new NetplayGame("Test", "gba", "ab", "crc:00000001:4", 4, "mgba_libretro", options);
            session = await NetplaySession.HostAsync(described, "Windows");
            Console.WriteLine("code " + session.Code);
        }
        else
        {
            (session, var wanted) = await NetplaySession.JoinAsync(arguments[1], "Windows");
            Console.WriteLine($"game {wanted.Title} {wanted.System} {wanted.Sha256} {wanted.ContentKey} {wanted.SizeBytes} {wanted.Core} {string.Join(",", wanted.Options)}");
            await session.AcceptAsync();
        }
        // The room lobby: Start is pressed once, as the PC's player would, when the other player is there and ready.
        var started = 0;
        void StartWhenReady()
        {
            if (session.Seats is { Count: > 1 } seats && seats.All(seat => seat.Status == "ready") && Interlocked.Exchange(ref started, 1) == 0)
                Task.Run(session.StartFromLobby);
        }
        if (arguments[0] == "host") { session.LobbyChanged += StartWhenReady; StartWhenReady(); }
        session.Notice += text => Console.WriteLine("notice " + text);
        session.Ended += why => { Console.WriteLine("ended " + why); Environment.Exit(0); };
        new Thread(() =>
        {
            while (true)
            {
                if (session.BeforeFrame(game)) { game.Run(session); session.AfterFrame(); Thread.Sleep(4); } else Thread.Sleep(2);
            }
        }) { IsBackground = true }.Start();
        while (Console.ReadLine() is { } line)
        {
            if (line == "leave") break;
            if (line == "drift") game.Drift();
        }
        session.Dispose();
        await Task.Delay(300);
    }
}

/// SessionTest's Device, the same to the last bit.
internal sealed class TestGame(bool joins) : INetplayGame
{
    private readonly Random _random = new(7);
    private long[] _memory = Enumerable.Range(0, 4096).Select(i => i * 31L + 7).ToArray();
    private long _hidden = 7;
    private int _frames, _since, _loads;

    public double Fps => 240;

    public byte[] Serialize()
    {
        // SessionTest's last byte (a clock there; 0 here), so both are the same size.
        var state = new byte[4 + 4096 * 8 + 1];
        BinaryPrimitives.WriteInt32BigEndian(state, _frames);
        for (var i = 0; i < 4096; i++) BinaryPrimitives.WriteInt64BigEndian(state.AsSpan(4 + i * 8), _memory[i]);
        return state;
    }

    public bool Unserialize(byte[] state)
    {
        Read(state);
        if (joins && _loads == 0) { Frame(0); Read(state); }
        _loads++;
        _since = 0;
        return true;
    }

    private void Read(byte[] state)
    {
        _frames = BinaryPrimitives.ReadInt32BigEndian(state);
        for (var i = 0; i < 4096; i++) _memory[i] = BinaryPrimitives.ReadInt64BigEndian(state.AsSpan(4 + i * 8));
        _hidden = _memory[0];
    }

    /// Its memory as SessionTest's Device gives it: the 4096 words, little-endian.
    public byte[] MemoryPieceHash(int piece, int pieces)
    {
        var bytes = new byte[4096 * 8];
        for (var i = 0; i < 4096; i++) BinaryPrimitives.WriteInt64LittleEndian(bytes.AsSpan(i * 8), _memory[i]);
        long from = (long)bytes.Length * piece / pieces, to = (long)bytes.Length * (piece + 1) / pieces;
        return SHA1.HashData(bytes.AsSpan((int)from, (int)(to - from)));
    }

    /// As SessionTest's Device.drift: this game now differs from the others'.
    public void Drift() { unchecked { _memory[4095]++; } }

    public (int buttons, short lx, short ly, short rx, short ry) LocalInput() =>
        (_random.Next(65536), Stick(), Stick(), Stick(), Stick());

    private short Stick() => (short)_random.Next(-32768, 32768);

    public void Run(NetplaySession session)
    {
        var all = 17L;
        for (var p = 0; p < 4; p++)
            all = unchecked(all * 1_000_003 + session.Buttons(p) * 65_537L + session.Axis(p, 0, 0) * 257L + session.Axis(p, 0, 1) * 17L + session.Axis(p, 1, 0) * 3L + session.Axis(p, 1, 1));
        Frame(all);
        if (++_since % 100 == 0) Console.WriteLine($"frame {_since} {_memory[(_frames - 1) & 4095]}");
    }

    private void Frame(long all)
    {
        unchecked
        {
            var at = _frames & 4095;
            _memory[at] = _memory[at] * 6_364_136_223_846_793_005L + all + _hidden;
            _hidden = _hidden * 31 + _memory[(at * 7) & 4095];
            _frames++;
        }
    }
}
