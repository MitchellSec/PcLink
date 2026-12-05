using System.Runtime.InteropServices;

namespace PCLink.Agent.Interop;

/// <summary>
/// Minimal Windows Core Audio (MMDevice API) interop: the default output device's master volume and mute, and the
/// names of the active output devices. Vtable order follows mmdeviceapi.h / endpointvolume.h exactly.
/// </summary>
internal static class CoreAudio
{
    private const int EDataFlowRender = 0;
    private const int ERoleMultimedia = 1;
    private const uint DeviceStateActive = 0x1;
    private const uint ClsctxAll = 0x17;
    private const uint StgmRead = 0;
    private static readonly Guid PkeyDeviceFriendlyNameFmt = new("a45c254e-df1c-4efd-8020-67d146a850e0");
    private const uint PkeyDeviceFriendlyNamePid = 14;
    private static Guid _eventContext = Guid.Empty;

    /// <summary>Master volume 0..100 and mute of the default output device; null when there is no output device.</summary>
    public static (int Volume, bool Muted)? GetVolume()
    {
        var vol = DefaultEndpointVolume();
        if (vol is null) return null;
        try
        {
            Check(vol.GetMasterVolumeLevelScalar(out float level));
            Check(vol.GetMute(out bool muted));
            return ((int)Math.Round(level * 100), muted);
        }
        finally { Marshal.ReleaseComObject(vol); }
    }

    public static void SetVolume(int level)
    {
        var vol = DefaultEndpointVolume() ?? throw new InvalidOperationException("No audio output device.");
        try
        {
            Check(vol.SetMasterVolumeLevelScalar(Math.Clamp(level, 0, 100) / 100f, ref _eventContext));
            if (level > 0) Check(vol.SetMute(false, ref _eventContext));
        }
        finally { Marshal.ReleaseComObject(vol); }
    }

    /// <summary>Friendly names of the active output devices, the default one first.</summary>
    public static List<string> OutputDevices()
    {
        var names = new List<string>();
        var enumerator = CreateEnumerator();
        if (enumerator is null) return names;
        try
        {
            string? defaultId = null;
            if (enumerator.GetDefaultAudioEndpoint(EDataFlowRender, ERoleMultimedia, out var def) == 0 && def is not null)
            {
                try { if (def.GetId(out var id) == 0) defaultId = id; if (FriendlyName(def) is { } n) names.Add(n); }
                finally { Marshal.ReleaseComObject(def); }
            }
            if (enumerator.EnumAudioEndpoints(EDataFlowRender, DeviceStateActive, out var coll) != 0 || coll is null) return names;
            try
            {
                Check(coll.GetCount(out uint count));
                for (uint i = 0; i < count && names.Count < 16; i++)
                {
                    if (coll.Item(i, out var dev) != 0 || dev is null) continue;
                    try
                    {
                        if (dev.GetId(out var id) == 0 && id == defaultId) continue;
                        if (FriendlyName(dev) is { } n) names.Add(n);
                    }
                    finally { Marshal.ReleaseComObject(dev); }
                }
            }
            finally { Marshal.ReleaseComObject(coll); }
        }
        finally { Marshal.ReleaseComObject(enumerator); }
        return names;
    }

    private static IAudioEndpointVolume? DefaultEndpointVolume()
    {
        var enumerator = CreateEnumerator();
        if (enumerator is null) return null;
        try
        {
            if (enumerator.GetDefaultAudioEndpoint(EDataFlowRender, ERoleMultimedia, out var dev) != 0 || dev is null) return null;
            try
            {
                var iid = typeof(IAudioEndpointVolume).GUID;
                Check(dev.Activate(ref iid, ClsctxAll, IntPtr.Zero, out object o));
                return (IAudioEndpointVolume)o;
            }
            finally { Marshal.ReleaseComObject(dev); }
        }
        finally { Marshal.ReleaseComObject(enumerator); }
    }

    private static IMMDeviceEnumerator? CreateEnumerator()
    {
        var type = Type.GetTypeFromCLSID(new Guid("BCDE0395-E52F-467C-8E3D-C4579291692E"));
        return type is null ? null : Activator.CreateInstance(type) as IMMDeviceEnumerator;
    }

    private static string? FriendlyName(IMMDevice dev)
    {
        if (dev.OpenPropertyStore(StgmRead, out var store) != 0 || store is null) return null;
        try
        {
            var key = new PropertyKey { FormatId = PkeyDeviceFriendlyNameFmt, PropertyId = PkeyDeviceFriendlyNamePid };
            var pv = new PropVariant();
            if (store.GetValue(ref key, ref pv) != 0) return null;
            try { return pv.Type == 31 /* VT_LPWSTR */ ? Marshal.PtrToStringUni(pv.Pointer) : null; }
            finally { PropVariantClear(ref pv); }
        }
        finally { Marshal.ReleaseComObject(store); }
    }

    private static void Check(int hr) { if (hr < 0) Marshal.ThrowExceptionForHR(hr); }

    [DllImport("ole32.dll")]
    private static extern int PropVariantClear(ref PropVariant pv);

    [StructLayout(LayoutKind.Sequential)]
    private struct PropertyKey { public Guid FormatId; public uint PropertyId; }

    [StructLayout(LayoutKind.Sequential)]
    private struct PropVariant
    {
        public ushort Type;
        public ushort Reserved1, Reserved2, Reserved3;
        public IntPtr Pointer;
        public IntPtr Extra;
    }

    [ComImport, Guid("A95664D2-9614-4F35-A746-DE8DB63617E6"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
    private interface IMMDeviceEnumerator
    {
        [PreserveSig] int EnumAudioEndpoints(int dataFlow, uint stateMask, out IMMDeviceCollection? devices);
        [PreserveSig] int GetDefaultAudioEndpoint(int dataFlow, int role, out IMMDevice? endpoint);
        [PreserveSig] int GetDevice([MarshalAs(UnmanagedType.LPWStr)] string id, out IMMDevice? device);
        [PreserveSig] int RegisterEndpointNotificationCallback(IntPtr client);
        [PreserveSig] int UnregisterEndpointNotificationCallback(IntPtr client);
    }

    [ComImport, Guid("0BD7A1BE-7A1A-44DB-8397-CC5392387B5E"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
    private interface IMMDeviceCollection
    {
        [PreserveSig] int GetCount(out uint count);
        [PreserveSig] int Item(uint index, out IMMDevice? device);
    }

    [ComImport, Guid("D666063F-1587-4E43-81F1-B948E807363F"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
    private interface IMMDevice
    {
        [PreserveSig] int Activate(ref Guid iid, uint clsCtx, IntPtr activationParams, [MarshalAs(UnmanagedType.IUnknown)] out object iface);
        [PreserveSig] int OpenPropertyStore(uint access, out IPropertyStore? store);
        [PreserveSig] int GetId([MarshalAs(UnmanagedType.LPWStr)] out string id);
        [PreserveSig] int GetState(out uint state);
    }

    [ComImport, Guid("886D8EEB-8CF2-4446-8D02-CDBA1DBDCF99"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
    private interface IPropertyStore
    {
        [PreserveSig] int GetCount(out uint count);
        [PreserveSig] int GetAt(uint index, out PropertyKey key);
        [PreserveSig] int GetValue(ref PropertyKey key, ref PropVariant value);
        [PreserveSig] int SetValue(ref PropertyKey key, ref PropVariant value);
        [PreserveSig] int Commit();
    }

    [ComImport, Guid("5CDF2C82-841E-4546-9722-0CF74078229A"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
    private interface IAudioEndpointVolume
    {
        [PreserveSig] int RegisterControlChangeNotify(IntPtr notify);
        [PreserveSig] int UnregisterControlChangeNotify(IntPtr notify);
        [PreserveSig] int GetChannelCount(out uint count);
        [PreserveSig] int SetMasterVolumeLevel(float levelDb, ref Guid eventContext);
        [PreserveSig] int SetMasterVolumeLevelScalar(float level, ref Guid eventContext);
        [PreserveSig] int GetMasterVolumeLevel(out float levelDb);
        [PreserveSig] int GetMasterVolumeLevelScalar(out float level);
        [PreserveSig] int SetChannelVolumeLevel(uint channel, float levelDb, ref Guid eventContext);
        [PreserveSig] int SetChannelVolumeLevelScalar(uint channel, float level, ref Guid eventContext);
        [PreserveSig] int GetChannelVolumeLevel(uint channel, out float levelDb);
        [PreserveSig] int GetChannelVolumeLevelScalar(uint channel, out float level);
        [PreserveSig] int SetMute([MarshalAs(UnmanagedType.Bool)] bool mute, ref Guid eventContext);
        [PreserveSig] int GetMute([MarshalAs(UnmanagedType.Bool)] out bool mute);
    }
}
