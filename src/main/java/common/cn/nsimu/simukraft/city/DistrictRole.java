package common.cn.nsimu.simukraft.city;

public enum DistrictRole {
    RESIDENT, OFFICIAL, MAYOR;

    public boolean canBuild() { return this == OFFICIAL || this == MAYOR; }
}
