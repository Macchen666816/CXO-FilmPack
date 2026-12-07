// Host-only diagnostic of LibRaw clip/unclip camera-linear output.
// It never alters the source RAW and writes only bounded samples/statistics.
#include <libraw/libraw.h>
#include <algorithm>
#include <array>
#include <cmath>
#include <cstdint>
#include <cstdio>
#include <fstream>
#include <iomanip>
#include <iostream>
#include <set>
#include <stdexcept>
#include <string>
#include <vector>

struct Image {
    int width, height, bits, maximum;
    float pre[4];
    std::string model;
    std::vector<uint16_t> rgb;
};
static void check(int result, const char* stage) {
    if (result) throw std::runtime_error(std::string(stage)+": "+LibRaw::strerror(result));
}
static Image decode(const char* file, int highlight) {
    LibRaw raw;
    raw.imgdata.rawparams.max_raw_memory_mb=768;
    auto& p=raw.imgdata.params;
    p.use_camera_wb=1; p.use_auto_wb=0;
    p.output_color=0; p.output_bps=16;
    p.gamm[0]=1; p.gamm[1]=1;
    p.no_auto_bright=1; p.bright=1; p.highlight=highlight;
    p.user_qual=3; p.half_size=0; p.user_flip=0;
    check(raw.open_file(file), "open");
    const auto sizes=raw.imgdata.sizes;
    const auto crop=sizes.raw_inset_crops[0];
    if(crop.cwidth>0 && crop.cheight>0 && crop.cleft>=sizes.left_margin && crop.ctop>=sizes.top_margin &&
       unsigned(crop.cleft-sizes.left_margin)+crop.cwidth<=sizes.width &&
       unsigned(crop.ctop-sizes.top_margin)+crop.cheight<=sizes.height) {
        p.cropbox[0]=crop.cleft-sizes.left_margin; p.cropbox[1]=crop.ctop-sizes.top_margin;
        p.cropbox[2]=crop.cwidth; p.cropbox[3]=crop.cheight;
    }
    Image result;
    result.bits=raw.imgdata.color.raw_bps;
    result.model=raw.imgdata.idata.model;
    check(raw.unpack(), "unpack");
    check(raw.dcraw_process(), "process");
    int colors,bps;
    raw.get_mem_image_format(&result.width,&result.height,&colors,&bps);
    if(colors!=3 || bps!=16) throw std::runtime_error("Expected RGB16");
    result.rgb.resize(size_t(result.width)*result.height*3);
    check(raw.copy_mem_image(result.rgb.data(),result.width*6,0), "copy");
    result.maximum=raw.imgdata.color.maximum;
    std::copy(raw.imgdata.color.pre_mul,raw.imgdata.color.pre_mul+4,result.pre);
    return result;
}
static int q15(double code, double norm, double ev) {
    return int(std::nearbyint(std::clamp(code*norm*std::exp2(ev),0.,32767.)));
}
static std::string stem(std::string file) {
    file=file.substr(file.find_last_of('/')+1);
    return file.substr(0,file.find_last_of('.'));
}
int main(int argc,char** argv) {
    if(argc<3) {std::cerr<<"usage: raw_headroom_probe output-dir raw...\n";return 1;}
    try {
        for(int arg=2;arg<argc;++arg) {
            std::cerr<<"Decode "<<argv[arg]<<" clip/unclip\n";
            const Image old=decode(argv[arg],0);
            const Image fresh=decode(argv[arg],1);
            if(old.width!=fresh.width || old.height!=fresh.height || old.maximum!=fresh.maximum)
                throw std::runtime_error("Metadata mismatch");
            const double minPre=*std::min_element(fresh.pre,fresh.pre+4);
            const double compensation=1./minPre;
            const double norm=old.maximum*std::exp2(15-old.bits)/65535.;
            uint64_t clipped=0, restoredDistinctCodeCount=0, nonHigh=0;
            long double err=0,squared=0,signedErr=0;
            double maxErr=0, minRestored=1e30, maxRestored=0;
            uint64_t safeCount=0;long double safeErr=0,safeSq=0,safeSigned=0,safeOld=0,safeNew=0;
            std::vector<uint64_t> safeHist(200001,0);
            std::set<int> clipCodes, oldNegCodes, restoredNegCodes, restoredEv0Codes, restoredEv1Codes;
            std::array<uint64_t,3> clipByChannel{}, highByChannel{}, recoveredBelowCeiling{};
            const int oldCeiling=q15(65535,norm,0);
            for(size_t i=0;i<old.rgb.size();++i) {
                const double restored=fresh.rgb[i]*compensation;
                if(old.rgb[i]==65535) {
                    ++clipped; ++clipByChannel[i%3];
                    minRestored=std::min(minRestored,restored);maxRestored=std::max(maxRestored,restored);
                    clipCodes.insert(fresh.rgb[i]);
                    oldNegCodes.insert(q15(old.rgb[i],norm,-2));
                    restoredNegCodes.insert(q15(restored,norm,-2));
                    restoredEv0Codes.insert(q15(restored,norm,0));
                    restoredEv1Codes.insert(q15(restored,norm,-1));
                    if(q15(restored,norm,-2)<oldCeiling) ++recoveredBelowCeiling[i%3];
                }
                if(fresh.rgb[i]==65535) ++highByChannel[i%3];
                if(old.rgb[i]>=128 && old.rgb[i]<=60000) {
                    const double delta=restored-old.rgb[i];
                    ++nonHigh;err+=std::abs(delta);squared+=delta*delta;signedErr+=delta;maxErr=std::max(maxErr,std::abs(delta));
                }
            }
            // Exclude a 7x7 neighbourhood of any old code above60000 to avoid
            // conflating AHD's clipping-dependent interpolation with scale bias.
            for(int y=3;y<old.height-3;++y) for(int x=3;x<old.width-3;++x) {
                bool safe=true;
                for(int dy=-3;dy<=3 && safe;++dy) for(int dx=-3;dx<=3 && safe;++dx) {
                    const size_t j=(size_t(y+dy)*old.width+x+dx)*3;
                    for(int c=0;c<3;++c) if(old.rgb[j+c]>60000) {safe=false;break;}
                }
                if(!safe) continue;
                const size_t j=(size_t(y)*old.width+x)*3;
                for(int c=0;c<3;++c) if(old.rgb[j+c]>=128) {
                    const double a=old.rgb[j+c],b=fresh.rgb[j+c]*compensation,d=b-a;
                    ++safeCount;safeErr+=std::abs(d);safeSq+=d*d;safeSigned+=d;safeOld+=a;safeNew+=b;
                    ++safeHist[std::min(size_t(200000),size_t(std::abs(d)))];
                }
            }
            auto percentile=[&](double f){uint64_t n=0;for(size_t i=0;i<safeHist.size();++i){n+=safeHist[i];if(n>=safeCount*f)return i;}return safeHist.size()-1;};
            const std::string prefix=std::string(argv[1])+"/"+stem(argv[arg]);
            std::ofstream sample(prefix+"-samples.tsv");
            sample<<"x\ty\told_r\told_g\told_b\tunclip_r\tunclip_g\tunclip_b\n";
            // 2048 uniformly spaced pixels and up to 2048 high pixels, no full RGB dumps.
            const size_t pixels=size_t(old.width)*old.height;
            const size_t uniformStride=std::max(size_t(1),pixels/2048);
            const size_t highStride=std::max(uint64_t(1),clipped/2048);
            size_t regular=0,high=0,seenHigh=0,sampleRows=0;
            for(size_t px=0;px<pixels;++px) {
                const size_t i=px*3;
                const bool isHigh=old.rgb[i]==65535 || old.rgb[i+1]==65535 || old.rgb[i+2]==65535;
                bool keep=regular<2048 && px%uniformStride==0;
                if(keep) ++regular;
                if(isHigh && (++seenHigh)%highStride==0 && high<2048) {keep=true;++high;}
                if(keep) {++sampleRows;sample<<px%old.width<<'\t'<<px/old.width<<'\t'<<old.rgb[i]<<'\t'<<old.rgb[i+1]<<'\t'<<old.rgb[i+2]<<'\t'<<fresh.rgb[i]<<'\t'<<fresh.rgb[i+1]<<'\t'<<fresh.rgb[i+2]<<'\n';}
            }
            auto arr=[](std::ostream& out,const auto& a){out<<'[';for(int i=0;i<3;++i){if(i)out<<',';out<<a[i];}out<<']';};
            std::ofstream out(prefix+".json");
            out<<std::setprecision(14)<<"{\n  \"file\": \""<<argv[arg]<<"\",\n  \"model\": \""<<old.model<<"\",\n  \"width\": "<<old.width<<", \"height\": "<<old.height<<", \"rawBps\": "<<old.bits<<", \"maximumAfterProcess\": "<<old.maximum<<",\n";
            out<<"  \"clipPreMul\": ["<<old.pre[0]<<','<<old.pre[1]<<','<<old.pre[2]<<','<<old.pre[3]<<"],\n  \"unclipPreMul\": ["<<fresh.pre[0]<<','<<fresh.pre[1]<<','<<fresh.pre[2]<<','<<fresh.pre[3]<<"],\n";
            out<<"  \"unclipToOldScale\": "<<compensation<<", \"normalizationScale\": "<<norm<<", \"oldClippedCeilingQ15\": "<<oldCeiling<<",\n";
            out<<"  \"oldClippedChannels\": "<<clipped<<", \"oldClippedByRgb\": ";arr(out,clipByChannel);out<<",\n  \"unclip65535ByRgb\": ";arr(out,highByChannel);out<<",\n";
            out<<"  \"newCodesAtOldClippedSamples\": "<<clipCodes.size()<<", \"restoredOldUnitsMin\": "<<(clipped?minRestored:0)<<", \"restoredOldUnitsMax\": "<<maxRestored<<",\n";
            out<<"  \"distinctQ15AtOldClippedSamples\": {\"oldMinus2Ev\": "<<oldNegCodes.size()<<", \"unclip0Ev\": "<<restoredEv0Codes.size()<<", \"unclipMinus1Ev\": "<<restoredEv1Codes.size()<<", \"unclipMinus2Ev\": "<<restoredNegCodes.size()<<"},\n";
            out<<"  \"minus2EvBelowOldCeilingByRgb\": ";arr(out,recoveredBelowCeiling);out<<",\n";
            out<<"  \"nonHighOldCodeRange\": [128,60000], \"nonHighChannels\": "<<nonHigh<<", \"nonHighAbsMeanCodeError\": "<<double(err/nonHigh)<<", \"nonHighSignedMeanCodeError\": "<<double(signedErr/nonHigh)<<", \"nonHighRmseCodeError\": "<<std::sqrt(double(squared/nonHigh))<<", \"nonHighMaxCodeError\": "<<maxErr<<",\n";
            out<<"  \"safeNonHigh7x7\": {\"channels\": "<<safeCount<<", \"absMeanCodeError\": "<<double(safeErr/safeCount)<<", \"signedMeanCodeError\": "<<double(safeSigned/safeCount)<<", \"rmseCodeError\": "<<std::sqrt(double(safeSq/safeCount))<<", \"meanNewToOldRatio\": "<<double(safeNew/safeOld)<<", \"absErrorP50P95P99\": ["<<percentile(.5)<<','<<percentile(.95)<<','<<percentile(.99)<<"]},\n";
            out<<"  \"sampleRows\": "<<sampleRows<<", \"note\": \"Independent LibRaw highlight0/1 full decodes; corrected unclip compared in old RGB16 units. Demosaic may differ near clipped channels. Distinct counts are pooled channels, not measured scene dynamic range.\"\n}\n";
            std::cout<<prefix<<".json scale="<<compensation<<" clipped="<<clipped<<" newCodes="<<clipCodes.size()<<" q15Minus2="<<restoredNegCodes.size()<<" MAE="<<double(err/nonHigh)<<'\n';
        }
    } catch(const std::exception& e) {std::cerr<<e.what()<<'\n';return 2;}
}
