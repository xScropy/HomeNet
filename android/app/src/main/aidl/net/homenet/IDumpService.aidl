package net.homenet;
interface IDumpService {
    void destroy() = 16777114; // fixed by Shizuku
    ParcelFileDescriptor netstats(boolean apps) = 1;
}
